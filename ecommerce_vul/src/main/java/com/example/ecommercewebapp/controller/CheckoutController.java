package com.example.ecommercewebapp.controller;

import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import jakarta.servlet.http.HttpSession;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Controller;
import org.springframework.ui.Model;
import org.springframework.web.bind.annotation.*;

import java.math.BigDecimal;
import java.util.*;

/**
 * VULNERABLE ON PURPOSE - cart and checkout flow.
 *
 * - /cart/add and /checkout trust client-submitted price, quantity and
 *   voucher discount instead of re-pricing server-side from the products
 *   table -> business-logic / price-tampering flaw (negative totals,
 *   >100% discounts, free items).
 * - /checkout accepts an optional userId straight from the request and
 *   uses it with no ownership/auth check -> you can place (and later view)
 *   an order "as" any existing user id -> broken access control / IDOR.
 * - orderStatus is taken directly from the request too -> mass assignment
 *   (an order can be submitted pre-marked "Delivered").
 * - shippingNotes is stored and later rendered with th:utext on the
 *   confirmation page and in the admin orders view -> stored XSS.
 * - No CSRF token on the POST endpoints.
 */
@Controller
public class CheckoutController {

    @Autowired
    private JdbcTemplate jdbcTemplate;

    @SuppressWarnings("unchecked")
    private List<Map<String, Object>> cart(HttpSession session) {
        List<Map<String, Object>> cart = (List<Map<String, Object>>) session.getAttribute("cart");
        if (cart == null) {
            cart = new ArrayList<>();
            session.setAttribute("cart", cart);
        }
        return cart;
    }

    @PostMapping("/cart/add")
    public String addToCart(@RequestParam String productId,
                             @RequestParam String productName,
                             @RequestParam BigDecimal price,          // client-supplied, not re-checked
                             @RequestParam(defaultValue = "1") Integer quantity,
                             @RequestParam(defaultValue = "0") BigDecimal discount, // client-supplied
                             HttpServletRequest request) {
        Map<String, Object> item = new HashMap<>();
        item.put("productId", productId);
        item.put("productName", productName);
        item.put("price", price);
        item.put("quantity", quantity);
        item.put("discount", discount);
        cart(request.getSession(true)).add(item);
        return "redirect:/checkout";
    }

    @GetMapping("/checkout")
    public String checkoutPage(HttpServletRequest request, Model model) {
        HttpSession session = request.getSession(true);
        // Checkout requires an active login - browsing and adding to cart
        // do not. Note this only checks that *some* session userId is set;
        // it does not confirm the session is still valid server-side in
        // any stronger way, and placeOrder() below still accepts a
        // different userId in the request than the one in session (IDOR).
        if (session.getAttribute("userId") == null) {
            return "redirect:/login?next=/checkout";
        }
        List<Map<String, Object>> items = cart(session);
        BigDecimal total = BigDecimal.ZERO;
        for (Map<String, Object> item : items) {
            BigDecimal price = (BigDecimal) item.get("price");
            BigDecimal discount = (BigDecimal) item.get("discount");
            int qty = (Integer) item.get("quantity");
            BigDecimal lineTotal = price.multiply(BigDecimal.valueOf(qty));
            BigDecimal discounted = lineTotal.subtract(lineTotal.multiply(discount).divide(BigDecimal.valueOf(100)));
            total = total.add(discounted);
        }
        model.addAttribute("items", items);
        model.addAttribute("total", total);
        return "checkout";
    }

    @PostMapping("/checkout")
    public String placeOrder(@RequestParam String shippingName,
                              @RequestParam(required = false) String shippingNotes,
                              HttpServletRequest request,
                              Model model) {
        HttpSession session = request.getSession(true);
        Object sessionUserAttr = session.getAttribute("userId");
        if (sessionUserAttr == null) {
            return "redirect:/login?next=/checkout";
        }

        UUID effectiveUserId;
        try {
            effectiveUserId = UUID.fromString(sessionUserAttr.toString().trim());
        } catch (IllegalArgumentException e) {
            model.addAttribute("error", "Invalid session user ID.");
            return "checkout";
        }

        List<Map<String, Object>> items = cart(session);
        if (items.isEmpty()) {
            return "redirect:/checkout";
        }

        List<String> createdOrderIds = new ArrayList<>();

        for (Map<String, Object> item : items) {
            UUID productId;
            try {
                productId = UUID.fromString(String.valueOf(item.get("productId")).trim());
            } catch (IllegalArgumentException e) {
                model.addAttribute("error", "Invalid product ID in cart.");
                return "checkout";
            }

            List<Map<String, Object>> productRows = jdbcTemplate.queryForList(
                    "SELECT product_name, product_price, voucher_discount FROM products WHERE id = ?",
                    productId);
            if (productRows.isEmpty()) {
                model.addAttribute("error", "One or more products in your cart no longer exist.");
                return "checkout";
            }

            Map<String, Object> dbProduct = productRows.get(0);
            String productName = String.valueOf(dbProduct.get("product_name"));
            BigDecimal price = new BigDecimal(String.valueOf(dbProduct.get("product_price")));
            BigDecimal discount = dbProduct.get("voucher_discount") != null
                    ? new BigDecimal(String.valueOf(dbProduct.get("voucher_discount")))
                    : BigDecimal.ZERO;
            if (discount.compareTo(BigDecimal.ZERO) < 0 || discount.compareTo(BigDecimal.valueOf(100)) > 0) {
                discount = BigDecimal.ZERO;
            }

            int qty = (Integer) item.get("quantity");
            if (qty <= 0) {
                model.addAttribute("error", "Invalid item quantity.");
                return "checkout";
            }

            BigDecimal lineTotal = price.multiply(BigDecimal.valueOf(qty));
            BigDecimal finalTotal = lineTotal.subtract(lineTotal.multiply(discount).divide(BigDecimal.valueOf(100)));

            UUID orderId = UUID.randomUUID();
            jdbcTemplate.update(
                    "INSERT INTO orders (id, user_id, product_id, name, product_name, products_bought, " +
                            "voucher_discount, product_price, quantity, total_price, order_date, order_status, shipping_notes) " +
                            "VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?, ?, now(), ?, ?)",
                    orderId, effectiveUserId, productId, shippingName, productName,
                    qty, discount, price, qty, finalTotal, "Pending", shippingNotes);
            createdOrderIds.add(orderId.toString());
        }

        session.removeAttribute("cart");
        model.addAttribute("orderIds", createdOrderIds);
        model.addAttribute("shippingNotes", shippingNotes);
        return "order-confirmation";
    }

    @GetMapping("/order/{id}")
    public String viewOrder(@PathVariable String id,
                            HttpServletRequest request,
                            HttpServletResponse response,
                            Model model) {
        UUID orderId;
        try {
            orderId = UUID.fromString(id.trim());
        } catch (IllegalArgumentException e) {
            response.setStatus(HttpServletResponse.SC_BAD_REQUEST);
            model.addAttribute("error", "Invalid order ID.");
            return "order-confirmation";
        }

        HttpSession session = request.getSession(false);
        Object sessionUserAttr = (session != null) ? session.getAttribute("userId") : null;
        if (sessionUserAttr == null) {
            return "redirect:/login?next=/order/" + orderId;
        }

        List<Map<String, Object>> rows = jdbcTemplate.queryForList(
                "SELECT o.id, o.user_id, o.product_name, o.quantity, o.total_price, o.order_status, " +
                        "o.shipping_notes, o.order_date, u.name, u.lastname, u.email_address " +
                        "FROM orders o JOIN users u ON u.id = o.user_id WHERE o.id = ?", orderId);
        if (rows.isEmpty()) {
            response.setStatus(HttpServletResponse.SC_NOT_FOUND);
            model.addAttribute("error", "Order not found");
            return "order-confirmation";
        }

        Map<String, Object> order = rows.get(0);
        String ownerId = String.valueOf(order.get("user_id"));
        String sessionUserId = sessionUserAttr.toString();
        String role = String.valueOf(session.getAttribute("role"));
        if (!ownerId.equals(sessionUserId) && !"admin".equals(role)) {
            response.setStatus(HttpServletResponse.SC_FORBIDDEN);
            model.addAttribute("error", "Access denied.");
            return "order-confirmation";
        }

        model.addAttribute("order", order);
        return "order-confirmation";
    }
}
