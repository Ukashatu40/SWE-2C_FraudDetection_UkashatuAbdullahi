package com.shieldpay.fraud.gateway.adapter.in.grpc;

import com.google.protobuf.ListValue;
import com.google.protobuf.Struct;
import com.google.protobuf.Value;
import com.google.rpc.Status;
import com.shieldpay.fraud.gateway.application.AdmitRequest;
import com.shieldpay.fraud.gateway.application.Caller;
import com.shieldpay.fraud.gateway.application.Inbound;
import com.shieldpay.fraud.gateway.application.RateLimiter.Quota;
import com.shieldpay.fraud.gateway.application.Verdict;
import com.shieldpay.fraud.gateway.application.Verdict.Allowed;
import com.shieldpay.fraud.gateway.application.Verdict.Refused;
import io.envoyproxy.envoy.config.core.v3.HeaderValueOption;
import io.envoyproxy.envoy.service.auth.v3.AttributeContext;
import io.envoyproxy.envoy.service.auth.v3.AuthorizationGrpc;
import io.envoyproxy.envoy.service.auth.v3.CheckRequest;
import io.envoyproxy.envoy.service.auth.v3.CheckResponse;
import io.envoyproxy.envoy.service.auth.v3.DeniedHttpResponse;
import io.envoyproxy.envoy.service.auth.v3.OkHttpResponse;
import io.envoyproxy.envoy.type.v3.HttpStatus;
import io.envoyproxy.envoy.type.v3.StatusCode;
import io.grpc.stub.StreamObserver;
import java.io.ByteArrayInputStream;
import java.net.URLDecoder;
import java.nio.charset.StandardCharsets;
import java.security.GeneralSecurityException;
import java.security.MessageDigest;
import java.security.cert.CertificateFactory;
import java.util.ArrayList;
import java.util.Base64;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import java.util.regex.Pattern;
import java.util.stream.Collectors;
import tools.jackson.databind.json.JsonMapper;

/** The question of Envoy before it forwards a request (external authorization). */
public final class AuthorizationGrpcService extends AuthorizationGrpc.AuthorizationImplBase {

    private static final String CLAIMS = "envoy.filters.http.jwt_authn";
    /** Anything else is replaced: the value is written to logs and sent back. */
    private static final Pattern CORRELATION_ID = Pattern.compile("[A-Za-z0-9-]{8,64}");

    private final AdmitRequest useCase;
    private final JsonMapper json = new JsonMapper();

    public AuthorizationGrpcService(AdmitRequest useCase) {
        this.useCase = useCase;
    }

    @Override
    public void check(CheckRequest request, StreamObserver<CheckResponse> observer) {
        Inbound inbound = inbound(request.getAttributes());
        observer.onNext(switch (useCase.admit(inbound)) {
            case Allowed a -> allowed(a, inbound);
            case Refused r -> refused(r, inbound);
        });
        observer.onCompleted();
    }

    private static Inbound inbound(AttributeContext a) {
        AttributeContext.HttpRequest http = a.getRequest().getHttp();
        Map<String, String> headers = http.getHeadersMap();
        String path = http.getPath();
        int query = path.indexOf('?');
        String id = headers.getOrDefault(Headers.CORRELATION, "");
        Map<String, Object> claims = a.getMetadataContext().getFilterMetadataMap().getOrDefault(CLAIMS, Struct.getDefaultInstance()).getFieldsOrDefault("claims", Value.getDefaultInstance())
                .getStructValue().getFieldsMap().entrySet().stream().collect(Collectors.toMap(Map.Entry::getKey, e -> plain(e.getValue())));
        return new Inbound(http.getMethod(), query < 0 ? path : path.substring(0, query), query < 0 ? "" : path.substring(query + 1), a.getSource().getAddress().getSocketAddress().getAddress(),
                CORRELATION_ID.matcher(id).matches() ? id : UUID.randomUUID().toString(), headers.containsKey("authorization"), claims,
                Optional.ofNullable(headers.get("x-api-key")).filter(k -> !k.isBlank()), thumbprint(a.getSource().getCertificate()), http.getRawBody().toByteArray());
    }

    private static Object plain(Value v) {
        return switch (v.getKindCase()) {
            case STRING_VALUE -> v.getStringValue();
            case NUMBER_VALUE -> v.getNumberValue();
            case BOOL_VALUE -> v.getBoolValue();
            case STRUCT_VALUE -> v.getStructValue().getFieldsMap().entrySet().stream().collect(Collectors.toMap(Map.Entry::getKey, e -> plain(e.getValue())));
            case LIST_VALUE -> list(v.getListValue());
            case NULL_VALUE, KIND_NOT_SET -> "";
        };
    }

    private static List<Object> list(ListValue values) {
        return values.getValuesList().stream().map(AuthorizationGrpcService::plain).toList();
    }

    /** RFC 8705: SHA-256 of the DER form, base64url. Envoy passes the certificate as URL-encoded PEM, after checking its chain. */
    private static Optional<String> thumbprint(String certificate) {
        if (certificate.isEmpty()) {
            return Optional.empty();
        }
        try {
            byte[] pem = URLDecoder.decode(certificate.replace("+", "%2B"), StandardCharsets.UTF_8).getBytes(StandardCharsets.US_ASCII);
            byte[] der = CertificateFactory.getInstance("X.509").generateCertificate(new ByteArrayInputStream(pem)).getEncoded();
            return Optional.of(Base64.getUrlEncoder().withoutPadding().encodeToString(MessageDigest.getInstance("SHA-256").digest(der)));
        } catch (GeneralSecurityException e) {
            return Optional.empty();
        }
    }

    private static CheckResponse allowed(Allowed a, Inbound r) {
        Caller c = a.caller();
        OkHttpResponse.Builder ok = OkHttpResponse.newBuilder().addHeaders(Headers.set(Headers.CORRELATION, r.correlationId())).addHeaders(Headers.set("x-client-id", c.clientId()))
                // In the cluster the sidecar of the service writes these four again, from the token that it has checked itself.
                .addHeaders(Headers.set(Headers.CLIENT, c.clientId())).addHeaders(Headers.set(Headers.SUBJECT, c.subject()))
                .addHeaders(Headers.set(Headers.SCOPE, words(c.scopes()))).addHeaders(Headers.set(Headers.MARKETS, words(c.markets())))
                .addHeadersToRemove("x-api-key").addAllResponseHeadersToAdd(forClient(a, r, 0));
        a.token().ifPresent(t -> ok.addHeaders(Headers.set("authorization", "Bearer " + t)));
        return CheckResponse.newBuilder().setStatus(Status.getDefaultInstance()).setOkResponse(ok).setDynamicMetadata(forLog(c.account())).build();
    }

    private CheckResponse refused(Refused f, Inbound r) {
        DeniedHttpResponse.Builder denied = DeniedHttpResponse.newBuilder().setStatus(HttpStatus.newBuilder().setCode(StatusCode.forNumber(f.reason().http())))
                .addAllHeaders(forClient(f, r, f.retryAfterSeconds())).addHeaders(Headers.set("content-type", "application/json"))
                .setBody(json.writeValueAsString(Map.of("code", f.reason().code(), "message", f.message(), "details", List.of())));
        if (f.reason().http() == 401) {
            denied.addHeaders(Headers.set("www-authenticate", "Bearer"));
        }
        return CheckResponse.newBuilder().setStatus(Status.newBuilder().setCode(f.reason().code())).setDeniedResponse(denied).build();
    }

    private static List<HeaderValueOption> forClient(Verdict v, Inbound r, long retryAfter) {
        List<HeaderValueOption> headers = new ArrayList<>();
        headers.add(Headers.set(Headers.CORRELATION, r.correlationId()));
        v.quota().ifPresent((Quota q) -> {
            headers.add(Headers.set("x-ratelimit-limit", Long.toString(q.limit())));
            headers.add(Headers.set("x-ratelimit-remaining", Long.toString(q.remaining())));
            headers.add(Headers.set("x-ratelimit-reset", Long.toString(q.resetSeconds())));
        });
        if (retryAfter > 0) {
            headers.add(Headers.set("retry-after", Long.toString(retryAfter)));
        }
        return headers;
    }

    private static Struct forLog(String account) {
        return Struct.newBuilder().putFields("account", Value.newBuilder().setStringValue(account).build()).build();
    }

    private static String words(Iterable<String> words) {
        return String.join(" ", words);
    }
}
