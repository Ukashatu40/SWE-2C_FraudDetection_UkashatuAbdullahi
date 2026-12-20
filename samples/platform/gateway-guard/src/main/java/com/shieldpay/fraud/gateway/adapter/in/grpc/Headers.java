package com.shieldpay.fraud.gateway.adapter.in.grpc;

import com.google.protobuf.ByteString;
import io.envoyproxy.envoy.config.core.v3.HeaderMap;
import io.envoyproxy.envoy.config.core.v3.HeaderValue;
import io.envoyproxy.envoy.config.core.v3.HeaderValueOption;
import io.envoyproxy.envoy.config.core.v3.HeaderValueOption.HeaderAppendAction;

/** Names that the gateway, the sidecars and the services share. */
final class Headers {

    static final String CORRELATION = "x-correlation-id";
    static final String CLIENT = "x-jwt-client-id";
    static final String SUBJECT = "x-jwt-subject";
    static final String SCOPE = "x-jwt-scope";
    static final String MARKETS = "x-jwt-markets";

    private Headers() {}

    /** Replaces a header of the same name, so a client cannot add one of its own. */
    static HeaderValueOption set(String name, String value) {
        return HeaderValueOption.newBuilder().setAppendAction(HeaderAppendAction.OVERWRITE_IF_EXISTS_OR_ADD).setKeepEmptyValue(true)
                .setHeader(HeaderValue.newBuilder().setKey(name).setValue(value)).build();
    }

    /** The external processor reads only the raw form. */
    static HeaderValueOption raw(String name, String value) {
        return HeaderValueOption.newBuilder().setAppendAction(HeaderAppendAction.OVERWRITE_IF_EXISTS_OR_ADD)
                .setHeader(HeaderValue.newBuilder().setKey(name).setRawValue(ByteString.copyFromUtf8(value))).build();
    }

    static String get(HeaderMap headers, String name) {
        for (HeaderValue h : headers.getHeadersList()) {
            if (h.getKey().equals(name)) {
                return h.getRawValue().isEmpty() ? h.getValue() : h.getRawValue().toStringUtf8();
            }
        }
        return "";
    }
}
