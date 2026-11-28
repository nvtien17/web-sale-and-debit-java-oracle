package vn.demo.salemng;

final class ApiException extends RuntimeException {
    private static final long serialVersionUID = 1L;
    private final int status;

    ApiException(int status, String message) {
        super(message);
        this.status = status;
    }

    ApiException(String message) {
        this(400, message);
    }

    int status() {
        return status;
    }
}
