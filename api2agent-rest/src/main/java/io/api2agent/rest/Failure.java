package io.api2agent.rest;

final class Failure extends Exception {
    private final RestExecutor.Code code;

    Failure(RestExecutor.Code code) {
        this.code = code;
    }

    RestExecutor.Code code() {
        return code;
    }
}
