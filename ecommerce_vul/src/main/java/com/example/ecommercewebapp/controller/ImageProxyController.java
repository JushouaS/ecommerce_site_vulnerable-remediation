package com.example.ecommercewebapp.controller;

import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import java.io.ByteArrayOutputStream;
import java.io.InputStream;
import java.net.HttpURLConnection;
import java.net.InetAddress;
import java.net.URI;
import java.net.URL;
import java.net.URLConnection;
import java.nio.charset.StandardCharsets;
import java.util.Locale;

@RestController
public class ImageProxyController {

    private static final int MAX_BYTES = 10_000_000;

    private static boolean isBlockedAddress(InetAddress addr) {
        return addr.isAnyLocalAddress()
                || addr.isLoopbackAddress()
                || addr.isLinkLocalAddress()
                || addr.isSiteLocalAddress()
                || addr.isMulticastAddress();
    }

    private static ResponseEntity<byte[]> textResponse(HttpStatus status, String message) {
        return ResponseEntity.status(status)
                .header(HttpHeaders.CONTENT_TYPE, "text/plain; charset=UTF-8")
                .body(message.getBytes(StandardCharsets.UTF_8));
    }

    @GetMapping("/image-proxy")
    public ResponseEntity<byte[]> proxy(@RequestParam String url) {
        try {
            if (url == null || url.isBlank()) {
                return textResponse(HttpStatus.BAD_REQUEST, "Missing URL");
            }

            URI uri = URI.create(url.trim());
            String scheme = uri.getScheme() == null ? "" : uri.getScheme().toLowerCase(Locale.ROOT);
            String host = uri.getHost();

            if (!uri.isAbsolute() || (!scheme.equals("http") && !scheme.equals("https"))
                    || host == null || host.isBlank()) {
                return textResponse(HttpStatus.BAD_REQUEST, "Invalid URL scheme or host");
            }

            InetAddress[] addresses = InetAddress.getAllByName(host);
            if (addresses.length == 0) {
                return textResponse(HttpStatus.BAD_GATEWAY, "Unable to resolve host");
            }
            for (InetAddress addr : addresses) {
                if (isBlockedAddress(addr)) {
                    return textResponse(HttpStatus.FORBIDDEN, "Blocked target host");
                }
            }

            URL target = uri.toURL();
            URLConnection conn = target.openConnection();
            conn.setConnectTimeout(5000);
            conn.setReadTimeout(8000);

            if (!(conn instanceof HttpURLConnection http)) {
                return textResponse(HttpStatus.BAD_REQUEST, "Unsupported protocol");
            }

            http.setInstanceFollowRedirects(false);
            int status = http.getResponseCode();
            if (status >= 300 && status < 400) {
                return textResponse(HttpStatus.BAD_REQUEST, "Redirects are not allowed");
            }
            if (status < 200 || status >= 300) {
                return textResponse(HttpStatus.BAD_GATEWAY, "Upstream fetch failed");
            }

            String contentType = conn.getContentType();
            if (contentType == null) {
                return textResponse(HttpStatus.UNSUPPORTED_MEDIA_TYPE, "Missing content type");
            }

            MediaType mediaType = MediaType.parseMediaType(contentType);
            if (!"image".equalsIgnoreCase(mediaType.getType())) {
                return textResponse(HttpStatus.UNSUPPORTED_MEDIA_TYPE, "Unsupported content type");
            }

            try (InputStream in = conn.getInputStream();
                 ByteArrayOutputStream out = new ByteArrayOutputStream()) {
                byte[] buf = new byte[8192];
                int n;
                int total = 0;
                while ((n = in.read(buf)) != -1) {
                    total += n;
                    if (total > MAX_BYTES) {
                        return textResponse(HttpStatus.PAYLOAD_TOO_LARGE, "Image exceeds size limit");
                    }
                    out.write(buf, 0, n);
                }
                return ResponseEntity.ok()
                        .contentType(mediaType)
                        .body(out.toByteArray());
            }
        } catch (IllegalArgumentException e) {
            return textResponse(HttpStatus.BAD_REQUEST, "Invalid URL");
        } catch (Exception e) {
            return textResponse(HttpStatus.BAD_GATEWAY, "Fetch failed");
        }
    }
}