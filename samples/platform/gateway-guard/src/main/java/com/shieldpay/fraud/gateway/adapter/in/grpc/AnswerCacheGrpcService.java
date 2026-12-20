package com.shieldpay.fraud.gateway.adapter.in.grpc;

import com.shieldpay.fraud.gateway.application.AnswerCache;
import com.shieldpay.fraud.gateway.application.Observer;
import com.google.protobuf.ByteString;
import io.envoyproxy.envoy.config.core.v3.HeaderMap;
import io.envoyproxy.envoy.service.ext_proc.v3.BodyResponse;
import io.envoyproxy.envoy.service.ext_proc.v3.ExternalProcessorGrpc;
import io.envoyproxy.envoy.service.ext_proc.v3.HeaderMutation;
import io.envoyproxy.envoy.service.ext_proc.v3.HeadersResponse;
import io.envoyproxy.envoy.service.ext_proc.v3.ImmediateResponse;
import io.envoyproxy.envoy.service.ext_proc.v3.ProcessingRequest;
import io.envoyproxy.envoy.service.ext_proc.v3.ProcessingResponse;
import io.envoyproxy.envoy.type.v3.HttpStatus;
import io.envoyproxy.envoy.type.v3.StatusCode;
import io.grpc.stub.StreamObserver;
import java.util.Optional;

/**
 * Answers a repeated question from the cache (external processing). Envoy calls it only for the route with a cache, and only
 * after the authorization, so a request without permission never gets here.
 */
public final class AnswerCacheGrpcService extends ExternalProcessorGrpc.ExternalProcessorImplBase {

    private final AnswerCache cache;
    private final Observer observer;

    public AnswerCacheGrpcService(AnswerCache cache, Observer observer) {
        this.cache = cache;
        this.observer = observer;
    }

    @Override
    public StreamObserver<ProcessingRequest> process(StreamObserver<ProcessingResponse> envoy) {
        return new StreamObserver<>() {

            private String key;
            private boolean good;

            @Override
            public void onNext(ProcessingRequest m) {
                envoy.onNext(switch (m.getRequestCase()) {
                    case REQUEST_HEADERS -> asked(m.getRequestHeaders().getHeaders());
                    case RESPONSE_HEADERS -> {
                        good = Headers.get(m.getResponseHeaders().getHeaders(), ":status").equals("200");
                        yield ProcessingResponse.newBuilder().setResponseHeaders(HeadersResponse.getDefaultInstance()).build();
                    }
                    case RESPONSE_BODY -> {
                        if (good) { // buffered mode: the body comes in one message. Its end-of-stream flag is not set, because gRPC trailers follow
                            cache.put(key, m.getResponseBody().getBody().toByteArray());
                        }
                        yield ProcessingResponse.newBuilder().setResponseBody(BodyResponse.getDefaultInstance()).build();
                    }
                    default -> throw new IllegalStateException("not configured: " + m.getRequestCase());
                });
            }

            private ProcessingResponse asked(HeaderMap h) {
                key = AnswerCache.key(Headers.get(h, Headers.CLIENT), Headers.get(h, Headers.SUBJECT), Headers.get(h, Headers.SCOPE), Headers.get(h, Headers.MARKETS), Headers.get(h, ":path"));
                Optional<byte[]> answer = cache.get(key);
                observer.cache(answer.isPresent());
                return answer.map(body -> ProcessingResponse.newBuilder().setImmediateResponse(ImmediateResponse.newBuilder().setStatus(HttpStatus.newBuilder().setCode(StatusCode.OK))
                                .setHeaders(HeaderMutation.newBuilder().addSetHeaders(Headers.raw("content-type", "application/json")).addSetHeaders(Headers.raw("x-cache", "hit"))).setBody(ByteString.copyFrom(body))).build())
                        .orElseGet(() -> ProcessingResponse.newBuilder().setRequestHeaders(HeadersResponse.getDefaultInstance()).build());
            }

            @Override
            public void onError(Throwable t) {
                // the client has gone away
            }

            @Override
            public void onCompleted() {
                envoy.onCompleted();
            }
        };
    }
}
