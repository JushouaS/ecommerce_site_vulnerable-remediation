package com.example.ecommercewebapp.controller;

import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Controller;
import org.springframework.ui.Model;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestParam;

import java.util.List;
import java.util.Map;
import java.util.UUID;

@Controller
public class CatalogController {

    @Autowired
    private JdbcTemplate jdbcTemplate;

    @GetMapping("/catalog")
    public String catalog(@RequestParam(required = false) String q, Model model) {
        if (q != null && !q.isBlank()) {
            model.addAttribute("searchTerm", q.trim());
        }
        return "catalog";
    }

    @GetMapping("/catalog/product")
    public String productDetail(@RequestParam String id, Model model) {
        UUID productId;
        try {
            productId = UUID.fromString(id.trim());
        } catch (IllegalArgumentException e) {
            model.addAttribute("error", "Invalid product ID format.");
            return "product";
        }

        String sql = "SELECT id, product_name, expiration_date, voucher_discount, " +
                "no_of_quantity, product_price, image_url FROM products WHERE id = ?";

        List<Map<String, Object>> rows;
        try {
            rows = jdbcTemplate.queryForList(sql, productId);
        } catch (Exception e) {
            model.addAttribute("error", "Unable to load product details.");
            return "product";
        }

        if (rows.isEmpty()) {
            model.addAttribute("notFoundMessage", "Product not found.");
            return "product";
        }

        model.addAttribute("product", rows.get(0));
        return "product";
    }
}