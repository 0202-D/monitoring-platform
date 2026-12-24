package com.monitoring.apigateway.testutil;

import java.math.BigInteger;
import java.nio.charset.StandardCharsets;
import java.security.KeyPair;
import java.security.KeyPairGenerator;
import java.security.Signature;
import java.time.Instant;
import java.util.Base64;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/** Test-only RS256 JWTs signed with an ephemeral key pair; no real credentials are used. */
public final class TestJwtUtil {

    public static final String TEST_ISSUER = "http://test-issuer";
    private static final String KEY_ID = "gateway-test-key";
    private static final Base64.Encoder B64 = Base64.getUrlEncoder().withoutPadding();
    private static final KeyPair KEY_PAIR = generateKeyPair();

    private TestJwtUtil() {
    }

    public static String validUserToken() {
        return issue(Map.of("email", "user@example.com"), 3600);
    }

    public static String issue(Map<String, Object> claims, long ttlSeconds) {
        long now = Instant.now().getEpochSecond();
        Map<String, Object> payload = new LinkedHashMap<>(claims);
        payload.put("iss", TEST_ISSUER);
        payload.put("sub", "test-subject-123");
        payload.put("iat", now);
        payload.put("exp", now + ttlSeconds);
        payload.put("realm_access", Map.of("roles", List.of("user")));
        return sign(payload);
    }

    public static String expiredToken() {
        long now = Instant.now().getEpochSecond();
        Map<String, Object> payload = new LinkedHashMap<>();
        payload.put("iss", TEST_ISSUER);
        payload.put("sub", "test-subject-123");
        payload.put("iat", now - 7200);
        payload.put("exp", now - 3600);
        payload.put("realm_access", Map.of("roles", List.of("user")));
        return sign(payload);
    }

    public static String wrongIssuerToken() {
        long now = Instant.now().getEpochSecond();
        Map<String, Object> payload = new LinkedHashMap<>();
        payload.put("iss", "http://wrong-issuer");
        payload.put("sub", "test-subject-123");
        payload.put("iat", now);
        payload.put("exp", now + 3600);
        return sign(payload);
    }

    public static String invalidToken() {
        return "not.a.jwt";
    }

    public static String invalidSignatureToken() {
        String[] parts = validUserToken().split("\\.");
        char replacement = parts[2].charAt(0) == 'A' ? 'B' : 'A';
        parts[2] = replacement + parts[2].substring(1);
        return String.join(".", parts);
    }

    public static String publicJwkSet() {
        var publicKey = (java.security.interfaces.RSAPublicKey) KEY_PAIR.getPublic();
        String modulus = base64Url(unsigned(publicKey.getModulus()));
        String exponent = base64Url(unsigned(publicKey.getPublicExponent()));
        return "{\"keys\":[{\"kty\":\"RSA\",\"use\":\"sig\",\"alg\":\"RS256\",\"kid\":\""
            + KEY_ID + "\",\"n\":\"" + modulus + "\",\"e\":\"" + exponent + "\"}]}";
    }

    private static String sign(Map<String, Object> payload) {
        try {
            String header = base64Url("{\"alg\":\"RS256\",\"typ\":\"JWT\",\"kid\":\"" + KEY_ID + "\"}");
            String body = base64Url(json(payload));
            String signingInput = header + "." + body;
            Signature signature = Signature.getInstance("SHA256withRSA");
            signature.initSign(KEY_PAIR.getPrivate());
            signature.update(signingInput.getBytes(StandardCharsets.US_ASCII));
            return signingInput + "." + base64Url(signature.sign());
        } catch (Exception e) {
            throw new IllegalStateException("Could not create test JWT", e);
        }
    }

    private static KeyPair generateKeyPair() {
        try {
            KeyPairGenerator generator = KeyPairGenerator.getInstance("RSA");
            generator.initialize(2048);
            return generator.generateKeyPair();
        } catch (Exception e) {
            throw new ExceptionInInitializerError(e);
        }
    }

    private static byte[] unsigned(BigInteger value) {
        byte[] bytes = value.toByteArray();
        if (bytes.length > 1 && bytes[0] == 0) {
            return java.util.Arrays.copyOfRange(bytes, 1, bytes.length);
        }
        return bytes;
    }

    private static String json(Map<String, Object> map) {
        StringBuilder result = new StringBuilder("{");
        boolean first = true;
        for (Map.Entry<String, Object> entry : map.entrySet()) {
            if (!first) result.append(',');
            first = false;
            result.append('"').append(escape(entry.getKey())).append("\":")
                .append(jsonValue(entry.getValue()));
        }
        return result.append('}').toString();
    }

    @SuppressWarnings("unchecked")
    private static String jsonValue(Object value) {
        if (value == null) return "null";
        if (value instanceof Number || value instanceof Boolean) return value.toString();
        if (value instanceof Map<?, ?> map) return json((Map<String, Object>) map);
        if (value instanceof List<?> list) {
            StringBuilder result = new StringBuilder("[");
            for (int i = 0; i < list.size(); i++) {
                if (i > 0) result.append(',');
                result.append(jsonValue(list.get(i)));
            }
            return result.append(']').toString();
        }
        return "\"" + escape(String.valueOf(value)) + "\"";
    }

    private static String escape(String value) {
        return value.replace("\\", "\\\\").replace("\"", "\\\"");
    }

    private static String base64Url(String value) {
        return base64Url(value.getBytes(StandardCharsets.UTF_8));
    }

    private static String base64Url(byte[] value) {
        return B64.encodeToString(value);
    }
}
