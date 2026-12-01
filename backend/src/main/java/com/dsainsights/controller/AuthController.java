package com.dsainsights.controller;

import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.CrossOrigin;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import javax.crypto.SecretKeyFactory;
import javax.crypto.spec.PBEKeySpec;
import java.security.MessageDigest;
import java.security.SecureRandom;
import java.time.Instant;
import java.util.HexFormat;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;

/**
 * Simple email + password register / login for API testing (Postman).
 * Accounts and tokens are kept in memory, so they reset when the server restarts.
 */
@RestController
@CrossOrigin(origins = "*")
@RequestMapping("/api/auth")
public class AuthController {

    private record Account(String userId, String name, String email, String salt, String hash, String createdAt) {}

    private final Map<String, Account> accounts = new ConcurrentHashMap<>(); // email -> account
    private final Map<String, String> sessions = new ConcurrentHashMap<>();  // token -> email
    private final SecureRandom random = new SecureRandom();

    @PostMapping("/register")
    public ResponseEntity<Map<String, Object>> register(@RequestBody(required = false) Map<String, Object> body) {
        String name = str(body, "name");
        String email = str(body, "email");
        String password = str(body, "password");
        if (name.isBlank() || email.isBlank() || password.isEmpty()) {
            return error(HttpStatus.BAD_REQUEST, "name, email and password are required");
        }
        if (!email.matches("^[^\\s@]+@[^\\s@]+\\.[^\\s@]+$")) {
            return error(HttpStatus.BAD_REQUEST, "Invalid email address");
        }
        if (password.length() < 6) {
            return error(HttpStatus.BAD_REQUEST, "Password must be at least 6 characters");
        }
        String key = email.toLowerCase();
        String salt = randomHex(16);
        Account acc = new Account("user_" + randomHex(6), name, key, salt, hash(password, salt), Instant.now().toString());
        if (accounts.putIfAbsent(key, acc) != null) {
            return error(HttpStatus.CONFLICT, "Email already registered");
        }
        Map<String, Object> res = new LinkedHashMap<>();
        res.put("message", "Registered successfully");
        res.put("user", publicUser(acc));
        return ResponseEntity.status(HttpStatus.CREATED).body(res);
    }

    @PostMapping("/login")
    public ResponseEntity<Map<String, Object>> login(@RequestBody(required = false) Map<String, Object> body) {
        String email = str(body, "email");
        String password = str(body, "password");
        if (email.isBlank() || password.isEmpty()) {
            return error(HttpStatus.BAD_REQUEST, "email and password are required");
        }
        Account acc = accounts.get(email.toLowerCase());
        if (acc == null || !MessageDigest.isEqual(
                hash(password, acc.salt()).getBytes(), acc.hash().getBytes())) {
            return error(HttpStatus.UNAUTHORIZED, "Invalid email or password");
        }
        String token = randomHex(24);
        sessions.put(token, acc.email());
        Map<String, Object> res = new LinkedHashMap<>();
        res.put("message", "Login successful");
        res.put("token", token);
        res.put("user", publicUser(acc));
        return ResponseEntity.ok(res);
    }

    @GetMapping("/me")
    public ResponseEntity<Map<String, Object>> me(@RequestHeader(value = "Authorization", required = false) String auth) {
        Account acc = accountFor(auth);
        if (acc == null) return error(HttpStatus.UNAUTHORIZED, "Not logged in");
        Map<String, Object> user = publicUser(acc);
        user.put("createdAt", acc.createdAt());
        return ResponseEntity.ok(Map.of("user", user));
    }

    @PostMapping("/logout")
    public ResponseEntity<Map<String, Object>> logout(@RequestHeader(value = "Authorization", required = false) String auth) {
        if (sessions.remove(token(auth)) == null) return error(HttpStatus.UNAUTHORIZED, "Not logged in");
        return ResponseEntity.ok(Map.of("message", "Logged out"));
    }

    // ---- helpers ----

    private Account accountFor(String auth) {
        String email = sessions.get(token(auth));
        return email == null ? null : accounts.get(email);
    }

    private static String token(String auth) {
        return auth == null ? "" : auth.replaceFirst("(?i)^Bearer\\s+", "").trim();
    }

    private static String str(Map<String, Object> body, String key) {
        Object v = body == null ? null : body.get(key);
        return v == null ? "" : v.toString().trim();
    }

    private static Map<String, Object> publicUser(Account a) {
        Map<String, Object> u = new LinkedHashMap<>();
        u.put("userId", a.userId());
        u.put("name", a.name());
        u.put("email", a.email());
        return u;
    }

    private static ResponseEntity<Map<String, Object>> error(HttpStatus status, String message) {
        return ResponseEntity.status(status).body(Map.of("error", message));
    }

    private String randomHex(int bytes) {
        byte[] b = new byte[bytes];
        random.nextBytes(b);
        return HexFormat.of().formatHex(b);
    }

    private static String hash(String password, String salt) {
        try {
            PBEKeySpec spec = new PBEKeySpec(password.toCharArray(), HexFormat.of().parseHex(salt), 65536, 256);
            byte[] out = SecretKeyFactory.getInstance("PBKDF2WithHmacSHA256").generateSecret(spec).getEncoded();
            return HexFormat.of().formatHex(out);
        } catch (Exception e) {
            throw new IllegalStateException("Password hashing failed", e);
        }
    }
}
