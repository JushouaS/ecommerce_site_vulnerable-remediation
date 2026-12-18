package com.example.ecommercewebapp.controller;

import jakarta.servlet.http.Cookie;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import jakarta.servlet.http.HttpSession;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.HttpHeaders;
import org.springframework.http.ResponseCookie;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Controller;
import org.springframework.ui.Model;
import org.springframework.web.bind.annotation.*;
import org.springframework.web.util.UriComponentsBuilder;

import java.util.List;
import java.util.Map;

@Controller
public class AuthController {

    @Autowired
    private JdbcTemplate jdbcTemplate;

    private boolean isSafeRelativeRedirect(String next) {
        return next != null
                && !next.isBlank()
                && next.startsWith("/")
                && !next.startsWith("//")
                && !next.contains("\\");
    }

    private void addAuthCookie(HttpServletResponse response, String name, String value, long maxAgeSeconds) {
        ResponseCookie cookie = ResponseCookie.from(name, value)
                .path("/")
                .httpOnly(true)
                .secure(true)
                .sameSite("Lax")
                .maxAge(maxAgeSeconds)
                .build();
        response.addHeader(HttpHeaders.SET_COOKIE, cookie.toString());
    }

    @GetMapping("/login")
    public String loginForm(@RequestParam(required = false) String error,
                            @RequestParam(required = false) String next,
                            Model model) {
        if (error != null) {
            model.addAttribute("error", error);
        }
        if (isSafeRelativeRedirect(next)) {
            model.addAttribute("next", next);
        }
        return "login";
    }

    @PostMapping("/login")
    public String login(@RequestParam String username,
                        @RequestParam String password,
                        @RequestParam(required = false) String next,
                        HttpServletRequest request,
                        HttpServletResponse response,
                        Model model) {
        String safeNext = isSafeRelativeRedirect(next) ? next : null;
        model.addAttribute("next", safeNext);

        String sql = "SELECT id, username, role, name, lastname FROM users " +
                "WHERE username = ? AND password = ?";

        List<Map<String, Object>> rows;
        try {
            rows = jdbcTemplate.queryForList(sql, username, password);
        } catch (Exception e) {
            model.addAttribute("error", "Unable to sign in right now.");
            return "login";
        }

        if (rows.isEmpty()) {
            model.addAttribute("error", "Invalid username or password.");
            return "login";
        }

        Map<String, Object> user = rows.get(0);

        HttpSession oldSession = request.getSession(false);
        if (oldSession != null) {
            oldSession.invalidate();
        }
        HttpSession session = request.getSession(true);
        String userId = user.get("id").toString();
        String role = String.valueOf(user.get("role"));

        session.setAttribute("userId", userId);
        session.setAttribute("username", user.get("username"));
        session.setAttribute("role", role);

        addAuthCookie(response, "role", role, -1);
        addAuthCookie(response, "userId", userId, -1);

        if (safeNext != null) {
            return "redirect:" + safeNext;
        }
        return "redirect:/catalog";
    }

    @GetMapping("/logout")
    public String logout(HttpServletRequest request, HttpServletResponse response) {
        HttpSession session = request.getSession(false);
        if (session != null) {
            session.invalidate();
        }
        for (String name : new String[]{"role", "userId"}) {
            addAuthCookie(response, name, "", 0);
            Cookie legacy = new Cookie(name, "");
            legacy.setPath("/");
            legacy.setMaxAge(0);
            legacy.setHttpOnly(true);
            legacy.setSecure(true);
            response.addCookie(legacy);
        }
        return "redirect:/login";
    }

    @GetMapping("/register")
    public String registerForm(@RequestParam(required = false) String next, Model model) {
        if (isSafeRelativeRedirect(next)) {
            model.addAttribute("next", next);
        }
        return "register";
    }

    @PostMapping("/register")
    public String register(@RequestParam String username,
                           @RequestParam String password,
                           @RequestParam String name,
                           @RequestParam String lastname,
                           @RequestParam(required = false) String role,
                           @RequestParam(required = false) String next,
                           Model model) {
        String effectiveRole = "user";

        jdbcTemplate.update(
                "INSERT INTO users (id, name, lastname, address, contact_number, email_address, username, password, role) " +
                        "VALUES (gen_random_uuid(), ?, ?, 'Not provided', 'Not provided', ?, ?, ?, ?)",
                name, lastname, username + "@example.com", username, password, effectiveRole);

        if (isSafeRelativeRedirect(next)) {
            String target = UriComponentsBuilder.fromPath("/login")
                    .queryParam("next", next)
                    .build()
                    .toUriString();
            return "redirect:" + target;
        }
        return "redirect:/login";
    }
}