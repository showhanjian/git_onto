package org.onto.console.web;

import jakarta.servlet.http.HttpServletRequest;
import org.springframework.stereotype.Component;

import java.net.URI;
import java.util.Locale;

/**
 * 写请求同源与意图头校验（设计 §9）。
 *
 * <p>写请求须携带 {@code X-Console-Intent: apply}；存在 Origin 头时须与本机同源，
 * 且拒绝 {@code Sec-Fetch-Site: cross-site}。默认仅监听 127.0.0.1，无登录态。</p>
 */
@Component
public class WriteRequestGuard {

    public static final String INTENT_HEADER = "X-Console-Intent";
    public static final String INTENT_VALUE = "apply";

    public void verify(HttpServletRequest request) {
        String intent = request.getHeader(INTENT_HEADER);
        if (!INTENT_VALUE.equals(intent)) {
            throw new ApiException(ErrorCode.BAD_REQUEST,
                    "写请求须携带 " + INTENT_HEADER + ": " + INTENT_VALUE);
        }
        String fetchSite = request.getHeader("Sec-Fetch-Site");
        if (fetchSite != null && "cross-site".equalsIgnoreCase(fetchSite.trim())) {
            throw new ApiException(ErrorCode.BAD_REQUEST, "拒绝跨源写请求");
        }
        String origin = request.getHeader("Origin");
        if (origin != null && !origin.isBlank() && !isSameOrigin(origin, request)) {
            throw new ApiException(ErrorCode.BAD_REQUEST, "拒绝跨源写请求: " + origin);
        }
    }

    private boolean isSameOrigin(String origin, HttpServletRequest request) {
        try {
            URI o = URI.create(origin.trim());
            String os = o.getScheme();
            String oh = o.getHost();
            int op = o.getPort() == -1 ? ("https".equalsIgnoreCase(os) ? 443 : 80) : o.getPort();
            String rs = request.getScheme();
            String rh = request.getServerName();
            int rp = request.getServerPort();
            if (os == null || oh == null || !os.equalsIgnoreCase(rs) || op != rp) {
                return false;
            }
            if (oh.equalsIgnoreCase(rh)) {
                return true;
            }
            // 本机回环别名（localhost <-> 127.0.0.1）视为同源
            boolean oLoop = isLoopback(oh);
            boolean rLoop = isLoopback(rh);
            return oLoop && rLoop;
        } catch (Exception e) {
            return false;
        }
    }

    private boolean isLoopback(String host) {
        String h = host.toLowerCase(Locale.ROOT);
        return "localhost".equals(h) || "127.0.0.1".equals(h) || "[::1]".equals(h) || "::1".equals(h);
    }
}
