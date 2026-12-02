package io.api2agent.rest;

sealed class Failure extends Exception permits OutboundNetwork.UnreviewedPeers {
    private final RestExecutor.Code code;

    Failure(RestExecutor.Code code) {
        this.code = code;
    }

    RestExecutor.Code code() {
        return code;
    }
}
