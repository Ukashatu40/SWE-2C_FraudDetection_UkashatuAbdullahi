package com.shieldpay.fraud.ingestion.adapter.in.grpc;

import com.shieldpay.fraud.ingestion.application.Client;
import io.grpc.Context;
import io.grpc.Contexts;
import io.grpc.Metadata;
import io.grpc.ServerCall;
import io.grpc.ServerCallHandler;
import io.grpc.ServerInterceptor;
import io.grpc.Status;
import java.util.Set;

/**
 * Reads who is calling from the headers that the sidecar writes after it has checked the token (configs/istio). Only the
 * gateway can reach this service, and the sidecar removes headers of the same name that a caller has sent.
 */
public final class ClientInterceptor implements ServerInterceptor {

    static final Context.Key<Client> CLIENT = Context.key("client");
    static final Metadata.Key<String> ID = header("x-jwt-client-id");
    static final Metadata.Key<String> SCOPE = header("x-jwt-scope");
    static final Metadata.Key<String> MARKETS = header("x-jwt-markets");

    private static Metadata.Key<String> header(String name) {
        return Metadata.Key.of(name, Metadata.ASCII_STRING_MARSHALLER);
    }

    @Override
    public <Q, R> ServerCall.Listener<Q> interceptCall(ServerCall<Q, R> call, Metadata headers, ServerCallHandler<Q, R> next) {
        String id = headers.get(ID);
        if (id == null || id.isBlank()) {
            call.close(Status.UNAUTHENTICATED.withDescription("no client"), new Metadata());
            return new ServerCall.Listener<>() {};
        }
        Client client = new Client(id, words(headers.get(SCOPE)), words(headers.get(MARKETS)));
        return Contexts.interceptCall(Context.current().withValue(CLIENT, client), call, headers, next);
    }

    private static Set<String> words(String s) {
        return s == null || s.isBlank() ? Set.of() : Set.copyOf(Set.of(s.strip().split(" +")));
    }
}
