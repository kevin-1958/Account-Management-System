package com.tanbo.account.net;

/**
 * 统一的接口业务异常：code 为服务端业务码（0 表示成功），httpStatus 为 HTTP 状态码（
 * 网络层错误时为 0），网络/解析类本地错误使用负数 code。
 */
public class ApiException extends Exception {

    /** 未设置服务器地址 */
    public static final int CODE_NO_BASE_URL = -1;
    /** 响应无法解析 */
    public static final int CODE_BAD_RESPONSE = -2;
    /** 连接超时 */
    public static final int CODE_TIMEOUT = -3;
    /** 网络错误 */
    public static final int CODE_NETWORK = -4;
    /** 本地未知错误 */
    public static final int CODE_UNKNOWN = -99;

    private final int code;
    private final int httpStatus;

    public ApiException(int code, String message) {
        this(code, message, 0);
    }

    public ApiException(int code, String message, int httpStatus) {
        super(message == null || message.isEmpty() ? "请求失败" : message);
        this.code = code;
        this.httpStatus = httpStatus;
    }

    public int getCode() {
        return code;
    }

    public int getHttpStatus() {
        return httpStatus;
    }

    /** 登录态失效（HTTP 401 或业务码 1004） */
    public boolean isAuthError() {
        return code == 1004 || httpStatus == 401;
    }
}
