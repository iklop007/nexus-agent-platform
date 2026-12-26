package com.nexus.agent.api;

import com.nexus.agent.security.Roles;
import jakarta.servlet.http.HttpServletRequest;
import org.springframework.http.HttpStatus;
import org.springframework.web.server.ResponseStatusException;

import java.util.LinkedHashMap;
import java.util.Map;

/** API 公共支持: 角色解析与响应包装。 */
final class ApiSupport {

    private ApiSupport() {}

    static final String ROLE_HEADER = "X-Nexus-Role";

    /** 从请求头解析角色(默认 viewer)。 */
    static String role(HttpServletRequest request) {
        String role = request.getHeader(ROLE_HEADER);
        return role == null || role.isBlank() ? Roles.VIEWER : role;
    }

    static void requireOperator(HttpServletRequest request) {
        if (!Roles.canOperate(role(request))) {
            throw new ResponseStatusException(HttpStatus.FORBIDDEN, "需要 operator 及以上角色");
        }
    }

    static void requireAdmin(HttpServletRequest request) {
        if (!Roles.canManage(role(request))) {
            throw new ResponseStatusException(HttpStatus.FORBIDDEN, "需要 admin 角色");
        }
    }

    static Map<String, Object> ok(String key, Object value) {
        Map<String, Object> m = new LinkedHashMap<>();
        m.put(key, value);
        return m;
    }

    static Map<String, Object> error(String message) {
        Map<String, Object> m = new LinkedHashMap<>();
        m.put("error", message);
        return m;
    }
}
