package com.hotelflow;

class Problem extends RuntimeException {
    final int status;

    Problem(int status, String code) {
        super(code);
        this.status = status;
    }

    static void require(boolean valid, String code) {
        if (!valid) throw new Problem(400, code);
    }

    static void check(boolean valid, String code) {
        if (!valid) throw new Problem(409, code);
    }

    static <T> T found(T value) {
        if (value == null) throw new Problem(404, "NOT_FOUND");
        return value;
    }
}
