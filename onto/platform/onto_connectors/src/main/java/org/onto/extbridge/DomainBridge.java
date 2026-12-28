package org.onto.extbridge;

import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import org.onto.common.OntoExchange;
import org.onto.ext.ExtHandler;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import java.io.IOException;

/** 额外端口（7312-7314）的 Spring MVC 桥接控制器。 */
@RestController
public class DomainBridge {
    private final ExtHandler handler;

    public DomainBridge(ExtHandler handler) {
        this.handler = handler;
    }

    @RequestMapping("/**")
    public void dispatch(HttpServletRequest req, HttpServletResponse resp) throws IOException {
        handler.handle(OntoExchange.of(req, resp));
    }
}
