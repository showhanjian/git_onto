package org.onto.common;

import java.io.IOException;

/** 业务 HTTP 处理器契约（替代 com.sun.net.httpserver.HttpHandler）。 */
@FunctionalInterface
public interface OntoHandler {
    void handle(OntoExchange ex) throws IOException;
}
