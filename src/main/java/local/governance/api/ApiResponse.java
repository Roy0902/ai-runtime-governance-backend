package local.governance.api;

import com.fasterxml.jackson.annotation.JsonProperty;

/**
 * Standard response envelope for the authentication API.
 *
 * <p>The OpenAI-compatible gateway deliberately keeps its own error shape and
 * is not wrapped by this type.
 */
public record ApiResponse<T>(
        @JsonProperty("CODE") String code,
        @JsonProperty("MESSAGE") String message,
        @JsonProperty("DATA") T data) {

    public static <T> ApiResponse<T> ok(T data) {
        return new ApiResponse<>("OK", "OK", data);
    }

    public static <T> ApiResponse<T> created(T data) {
        return new ApiResponse<>("CREATED", "Created", data);
    }

    public static <T> ApiResponse<T> accepted(String message, T data) {
        return new ApiResponse<>("ACCEPTED", message, data);
    }

    public static <T> ApiResponse<T> accepted(T data) {
        return accepted("Accepted", data);
    }

    public static ApiResponse<Void> noContent() {
        return new ApiResponse<>("OK", "OK", null);
    }

    public static <T> ApiResponse<T> error(String code, String message, T data) {
        return new ApiResponse<>(code, message, data);
    }
}
