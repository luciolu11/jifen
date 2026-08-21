package com.lys.points.interfaces.security;

import com.lys.points.application.AppRegistry;
import com.lys.points.common.ApiResponse;
import com.lys.points.common.BizException;
import com.lys.points.common.ErrorCode;
import com.lys.points.common.TraceContext;
import com.lys.points.common.util.HashUtil;
import com.lys.points.config.PointsProperties;
import com.lys.points.infrastructure.cache.NonceStore;
import com.lys.points.infrastructure.persistence.po.AppInfo;
import com.fasterxml.jackson.databind.ObjectMapper;
import jakarta.servlet.FilterChain;
import jakarta.servlet.ServletException;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.core.annotation.Order;
import org.springframework.http.MediaType;
import org.springframework.stereotype.Component;
import org.springframework.web.filter.OncePerRequestFilter;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.util.Arrays;
import java.util.Set;

/**
 * 开放接口的 HMAC-SHA256 验签。
 * <p>
 * 待签名串包含 HTTP 方法与请求路径，是为了防止把一个接口上的合法签名重放到另一个接口
 * （例如把「发放 100」的签名转投到参数结构相同的扣减接口）。
 */
@Component
@Order(20)
public class HmacAuthFilter extends OncePerRequestFilter {

    private static final Logger log = LoggerFactory.getLogger(HmacAuthFilter.class);
    private static final String PROTECTED_PREFIX = "/openapi/";

    private final AppRegistry appRegistry;
    private final NonceStore nonceStore;
    private final PointsProperties properties;
    private final ObjectMapper objectMapper;

    public HmacAuthFilter(AppRegistry appRegistry, NonceStore nonceStore,
                          PointsProperties properties, ObjectMapper objectMapper) {
        this.appRegistry = appRegistry;
        this.nonceStore = nonceStore;
        this.properties = properties;
        this.objectMapper = objectMapper;
    }

    @Override
    protected boolean shouldNotFilter(HttpServletRequest request) {
        return !request.getRequestURI().startsWith(PROTECTED_PREFIX);
    }

    @Override
    protected void doFilterInternal(HttpServletRequest request, HttpServletResponse response,
                                    FilterChain chain) throws ServletException, IOException {
        // 验签要读一次请求体，@RequestBody 还要再读一次，必须用可重读的包装
        CachedBodyRequest wrapped = new CachedBodyRequest(request);
        try {
            String appId = authenticate(wrapped);
            AppContextHolder.set(appId);
            TraceContext.setAppId(appId);
            chain.doFilter(wrapped, response);
        } catch (BizException e) {
            log.warn("开放接口验签失败：uri={}, code={}", request.getRequestURI(), e.getErrorCode());
            writeError(response, e.getErrorCode(), e.getMessage());
        } finally {
            AppContextHolder.clear();
        }
    }

    private String authenticate(CachedBodyRequest request) {
        String appId = header(request, "X-App-Id");
        String timestamp = header(request, "X-Timestamp");
        String nonce = header(request, "X-Nonce");
        String signature = header(request, "X-Signature");

        long skew = Math.abs(Instant.now().toEpochMilli() - parseTimestamp(timestamp));
        if (skew > properties.getSecurity().getSignatureToleranceSeconds() * 1000) {
            throw new BizException(ErrorCode.SIGNATURE_EXPIRED);
        }

        AppInfo app = appRegistry.require(appId);
        checkIpWhitelist(app, request.getRemoteAddr());

        String signContent = request.getMethod() + "\n"
                + request.getRequestURI() + "\n"
                + timestamp + "\n"
                + nonce + "\n"
                + HashUtil.sha256Hex(request.bodyAsString());

        if (!matches(signContent, signature, app)) {
            throw new BizException(ErrorCode.UNAUTHORIZED);
        }
        // 验签通过后才记 nonce，避免攻击者用伪造签名刷爆 nonce 空间
        if (!nonceStore.tryUse(appId, nonce)) {
            throw new BizException(ErrorCode.NONCE_REUSED);
        }
        return appId;
    }

    /** 轮换期内旧密钥仍然有效，给接入方留出切换窗口，否则轮换必然造成一段时间的调用失败。 */
    private boolean matches(String signContent, String signature, AppInfo app) {
        if (HashUtil.constantTimeEquals(
                HashUtil.hmacSha256Base64(signContent, app.getAppSecret()), signature)) {
            return true;
        }
        return app.isPrevSecretUsableAt(Instant.now())
                && HashUtil.constantTimeEquals(
                        HashUtil.hmacSha256Base64(signContent, app.getPrevSecret()), signature);
    }

    private void checkIpWhitelist(AppInfo app, String remoteAddr) {
        String whitelist = app.getIpWhitelist();
        if (whitelist == null || whitelist.isBlank()) {
            return;
        }
        Set<String> allowed = Set.copyOf(Arrays.stream(whitelist.split(","))
                .map(String::trim).filter(s -> !s.isEmpty()).toList());
        if (!allowed.contains(remoteAddr)) {
            throw new BizException(ErrorCode.IP_NOT_ALLOWED);
        }
    }

    private static String header(HttpServletRequest request, String name) {
        String value = request.getHeader(name);
        if (value == null || value.isBlank()) {
            throw new BizException(ErrorCode.UNAUTHORIZED, "缺少请求头 " + name);
        }
        return value;
    }

    private static long parseTimestamp(String timestamp) {
        try {
            return Long.parseLong(timestamp);
        } catch (NumberFormatException e) {
            throw new BizException(ErrorCode.UNAUTHORIZED, "X-Timestamp 格式非法");
        }
    }

    private void writeError(HttpServletResponse response, ErrorCode code, String message)
            throws IOException {
        response.setStatus(code.httpStatus().value());
        response.setContentType(MediaType.APPLICATION_JSON_VALUE);
        response.setCharacterEncoding(StandardCharsets.UTF_8.name());
        objectMapper.writeValue(response.getWriter(), ApiResponse.fail(code, message, null));
    }
}
