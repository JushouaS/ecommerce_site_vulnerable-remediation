package com.example.ecommercewebapp.filter;

import jakarta.servlet.*;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import jakarta.servlet.http.HttpSession;
import org.springframework.stereotype.Component;

import java.io.IOException;
import java.util.Set;

/**
 * Enforces server-side session role verification for admin pages and admin APIs.
 */
@Component
public class AdminAccessFilter implements Filter {

    private static final Set<String> PROTECTED_PAGES =
            Set.of("/dashboard", "/users", "/products", "/orders", "/analytics");

    @Override
    public void doFilter(ServletRequest req, ServletResponse res, FilterChain chain)
            throws IOException, ServletException {
        HttpServletRequest request = (HttpServletRequest) req;
        HttpServletResponse response = (HttpServletResponse) res;
        String path = request.getRequestURI();

        boolean isAdminPage = PROTECTED_PAGES.contains(path) || path.startsWith("/admin/");
        boolean isAdminApi = path.startsWith("/api/users")
                || path.startsWith("/api/orders")
                || path.startsWith("/api/analytics");

        if (isAdminPage || isAdminApi) {
            HttpSession session = request.getSession(false);
            String role = (session != null) ? (String) session.getAttribute("role") : null;
            if (!"admin".equals(role)) {
                if (isAdminApi) {
                    response.setStatus(HttpServletResponse.SC_FORBIDDEN);
                    response.setContentType("application/json");
                    response.getWriter().write("{\"error\":\"Admin access required\"}");
                } else {
                    response.sendRedirect("/login?error=" +
                            java.net.URLEncoder.encode("Admin access required", "UTF-8"));
                }
                return;
            }
        }

        chain.doFilter(req, res);
    }
}
