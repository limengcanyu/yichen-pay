package io.github.rock.yichen.pay.app.security;

import java.io.IOException;

/** 请求体实际读取量超过配置上限。 */
public class PayloadTooLargeException extends IOException {

    public PayloadTooLargeException(long maxBytes) {
        super("请求体超过最大允许大小: " + maxBytes + " bytes");
    }
}
