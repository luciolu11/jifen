package com.lys.points.interfaces.admin;

import com.lys.points.common.TraceContext;
import com.lys.points.infrastructure.persistence.mapper.AdminMapper;
import com.lys.points.infrastructure.persistence.po.AdminRows;
import com.lys.points.interfaces.security.CachedBodyRequest;
import jakarta.servlet.FilterChain;
import jakarta.servlet.ServletException;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.core.annotation.Order;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.stereotype.Component;
import org.springframework.web.filter.OncePerRequestFilter;

import java.io.IOException;
import java.time.Clock;
import java.util.Set;

/**
 * 后台写操作的审计日志。
 * <p>
 * 只记录写操作：查询也记的话，一次列表翻页就能刷出上百条日志，真正需要追责的操作会被淹没。
 * <p>
 * 日志在 finally 里写，成功与失败都留痕——「谁尝试过但失败了」往往比「谁成功了」更有价值。
 */
@Component
@Order(30)
public class AuditLogFilter extends OncePerRequestFilter {

    private static final Logger log = LoggerFactory.getLogger(AuditLogFilter.class);
    private static final Set<String> WRITE_METHODS = Set.of("POST", "PUT", "PATCH", "DELETE");
    private static final int MAX_BODY_LENGTH = 4000;

    private final AdminMapper adminMapper;
    private final Clock clock;

    public AuditLogFilter(AdminMapper adminMapper, Clock clock) {
        this.adminMapper = adminMapper;
        this.clock = clock;
    }

    @Override
    protected boolean shouldNotFilter(HttpServletRequest request) {
        return !request.getRequestURI().startsWith("/admin/")
                || !WRITE_METHODS.contains(request.getMethod())
                || request.getRequestURI().endsWith("/auth/login");
    }

    @Override
    protected void doFilterInternal(HttpServletRequest request, HttpServletResponse response,
                                    FilterChain chain) throws ServletException, IOException {
        CachedBodyRequest wrapped = new CachedBodyRequest(request);
        long startedAt = System.currentTimeMillis();
        String error = null;
        try {
            chain.doFilter(wrapped, response);
        } catch (RuntimeException | IOException | ServletException e) {
            error = e.toString();
            throw e;
        } finally {
            record(wrapped, response, startedAt, error);
        }
    }

    private void record(CachedBodyRequest request, HttpServletResponse response,
                        long startedAt, String error) {
        try {
            var authentication = SecurityContextHolder.getContext().getAuthentication();
            AdminRows.AuditLog entry = new AdminRows.AuditLog();
            entry.setOperatorId(authentication == null ? "anonymous" : authentication.getName());
            entry.setOperatorName(entry.getOperatorId());
            entry.setOperation(request.getMethod() + " " + request.getRequestURI());
            entry.setTargetType(resolveTargetType(request.getRequestURI()));
            entry.setTargetId(request.getParameter("userId"));
            entry.setRequestUri(request.getRequestURI());
            entry.setRequestMethod(request.getMethod());
            entry.setRequestBody(truncate(request.bodyAsString()));
            entry.setResponseCode(String.valueOf(response.getStatus()));
            entry.setSuccess(error == null && response.getStatus() < 400);
            entry.setErrorMessage(error);
            entry.setClientIp(request.getRemoteAddr());
            entry.setUserAgent(truncateHeader(request.getHeader("User-Agent")));
            entry.setTraceId(TraceContext.currentTraceId());
            entry.setCostMs((int) (System.currentTimeMillis() - startedAt));
            entry.setCreatedAt(clock.instant());
            adminMapper.insertAuditLog(entry);
        } catch (RuntimeException e) {
            // 审计写失败不能影响业务响应，但必须留下痕迹供排查
            log.error("审计日志写入失败：uri={}", request.getRequestURI(), e);
        }
    }

    private static String resolveTargetType(String uri) {
        if (uri.contains("/adjustments")) {
            return "ADJUST";
        }
        if (uri.contains("/recon")) {
            return "RECON";
        }
        if (uri.contains("/repair")) {
            return "ACCOUNT";
        }
        return "OTHER";
    }

    private static String truncate(String body) {
        if (body == null || body.isBlank()) {
            return null;
        }
        return body.length() <= MAX_BODY_LENGTH ? body : body.substring(0, MAX_BODY_LENGTH);
    }

    private static String truncateHeader(String value) {
        if (value == null) {
            return null;
        }
        return value.length() <= 255 ? value : value.substring(0, 255);
    }
}
