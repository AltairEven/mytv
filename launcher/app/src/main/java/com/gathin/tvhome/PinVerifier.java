package com.gathin.tvhome;

import java.security.GeneralSecurityException;
import java.security.MessageDigest;
import java.util.Arrays;
import javax.crypto.SecretKeyFactory;
import javax.crypto.spec.PBEKeySpec;

final class PinVerifier {
    static final int ITERATIONS = 120000;
    static final long COOLDOWN_MS = 30_000;

    /** The stored deadline is wall time; a clock set back must not stretch one cooldown into a long lockout. */
    static long cooldownLeft(long retryAfter, long now) {
        long left = retryAfter - now;
        return left > COOLDOWN_MS ? 0 : Math.max(0, left);
    }

    static byte[] hex(String value, int size) {
        if (value == null || !value.matches("[0-9a-f]{" + (size * 2) + "}"))
            throw new IllegalArgumentException("校验信息格式错误");
        byte[] bytes = new byte[size];
        for (int i = 0; i < size; i++) bytes[i] = (byte) Integer.parseInt(value.substring(i * 2, i * 2 + 2), 16);
        return bytes;
    }

    static boolean verify(char[] pin, String salt, String digest) throws GeneralSecurityException {
        PBEKeySpec spec = null;
        try {
            spec = new PBEKeySpec(pin, hex(salt, 16), ITERATIONS, 256);
            byte[] actual = SecretKeyFactory.getInstance("PBKDF2WithHmacSHA256").generateSecret(spec).getEncoded();
            try { return MessageDigest.isEqual(actual, hex(digest, 32)); }
            finally { Arrays.fill(actual, (byte) 0); }
        } finally { if (spec != null) spec.clearPassword(); Arrays.fill(pin, '\0'); }
    }
}
