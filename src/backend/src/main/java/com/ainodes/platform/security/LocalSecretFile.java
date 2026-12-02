package com.ainodes.platform.security;

import com.fasterxml.jackson.databind.ObjectMapper;
import javax.crypto.Cipher;
import javax.crypto.spec.GCMParameterSpec;
import javax.crypto.spec.SecretKeySpec;
import java.nio.charset.StandardCharsets;
import java.nio.file.*;
import java.nio.file.attribute.PosixFilePermission;
import java.util.*;

/** AES-256-GCM operator configuration; the key is a separate local 0600 file. */
public final class LocalSecretFile {
    private LocalSecretFile() {}
    public static String read(Path encrypted, Path key, String context, ObjectMapper mapper) {
        try {
            secureFile(encrypted); secureFile(key);
            if (Files.size(encrypted) > 1_048_576 || Files.size(key) != 32) throw new IllegalArgumentException();
            byte[] secret = Files.readAllBytes(key);
            try {
                var envelope = mapper.readTree(Files.readAllBytes(encrypted));
                if (envelope.path("version").asInt() != 1) throw new IllegalArgumentException();
                byte[] nonce = Base64.getDecoder().decode(envelope.path("nonce").asText());
                if (nonce.length != 12) throw new IllegalArgumentException();
                Cipher cipher = Cipher.getInstance("AES/GCM/NoPadding");
                cipher.init(Cipher.DECRYPT_MODE, new SecretKeySpec(secret, "AES"), new GCMParameterSpec(128, nonce));
                cipher.updateAAD(context.getBytes(StandardCharsets.UTF_8));
                return new String(cipher.doFinal(Base64.getDecoder().decode(envelope.path("ciphertext").asText())), StandardCharsets.UTF_8);
            } finally { Arrays.fill(secret, (byte) 0); }
        } catch (Exception e) {
            // Never include envelope contents, URL credentials, key bytes or decryption exceptions in API/logs.
            throw new IllegalStateException("本地加密配置无法读取：请检查独立密钥、文件权限及配置完整性");
        }
    }
    private static void secureFile(Path path) throws Exception {
        if (!path.isAbsolute() || Files.isSymbolicLink(path) || !Files.isRegularFile(path, LinkOption.NOFOLLOW_LINKS)) throw new IllegalArgumentException();
        Set<PosixFilePermission> permissions = Files.getPosixFilePermissions(path, LinkOption.NOFOLLOW_LINKS);
        if (permissions.stream().anyMatch(p -> p.name().startsWith("GROUP_") || p.name().startsWith("OTHERS_"))) throw new IllegalArgumentException();
    }
}
