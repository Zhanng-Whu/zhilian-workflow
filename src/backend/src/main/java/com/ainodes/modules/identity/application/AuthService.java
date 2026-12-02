package com.ainodes.modules.identity.application;

import com.ainodes.modules.identity.domain.Account;
import com.ainodes.modules.identity.domain.AuthSession;
import com.ainodes.modules.identity.domain.PasswordReset;
import com.ainodes.modules.identity.infrastructure.persistence.AccountRepository;
import com.ainodes.modules.identity.infrastructure.persistence.AuthSessionRepository;
import com.ainodes.modules.identity.infrastructure.persistence.PasswordResetRepository;
import jakarta.servlet.http.HttpServletRequest;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.http.HttpStatus;
import org.springframework.web.server.ResponseStatusException;

import javax.crypto.SecretKeyFactory;
import javax.crypto.spec.PBEKeySpec;
import java.security.MessageDigest;
import java.security.SecureRandom;
import java.time.LocalDateTime;
import java.util.Base64;
import java.util.Optional;
import java.util.UUID;
import java.util.List;
import java.util.Locale;

@Service
public class AuthService {

    @Autowired private AccountRepository accountRepo;
    @Autowired private AuthSessionRepository sessionRepo;
    @Autowired private WorkspaceAccessService workspaceAccess;
    @Autowired private PasswordResetRepository resetRepo;
    @Autowired private AuditService audit;
    @jakarta.persistence.PersistenceContext private jakarta.persistence.EntityManager entityManager;

    @Value("${auth.session-days:14}")
    private int sessionDays;

    private final SecureRandom random = new SecureRandom();

    public record AuthResult(Account account, String token, LocalDateTime expiresAt) {}

    @Transactional
    public AuthResult register(String username, String password, String name, String email) {
        return register(username,password,name,email,null);
    }

    @Transactional
    public AuthResult register(String username, String password, String name, String email, HttpServletRequest request) {
        String normalized = normalizeUsername(username);
        validateUsername(normalized);
        validatePassword(password);
        if (accountRepo.existsByUsernameIgnoreCase(normalized)) {
            throw new ResponseStatusException(HttpStatus.CONFLICT, "用户名已存在");
        }

        Account account = new Account();
        account.setId(UUID.randomUUID().toString());
        account.setUsername(normalized);
        account.setName(validateDisplayName(name, normalized));
        account.setEmail(email == null || email.isBlank() ? null : email.trim());
        account.setPasswordHash(hashPassword(password));
        account.setRole("MEMBER");
        account = accountRepo.save(account);
        workspaceAccess.createPersonal(account.getId(), account.getName() + "的个人组织");
        return createSession(account,request);
    }

    @Transactional
    public AuthResult login(String username, String password) { return login(username,password,null); }

    @Transactional
    public AuthResult login(String username, String password, HttpServletRequest request) {
        String normalized = normalizeUsername(username);
        Account account = accountRepo.findByUsernameIgnoreCase(normalized)
            .orElseThrow(() -> new ResponseStatusException(HttpStatus.UNAUTHORIZED, "用户名或密码错误"));
        account = accountRepo.findLockedById(account.getId()).orElseThrow();
        entityManager.refresh(account,jakarta.persistence.LockModeType.PESSIMISTIC_WRITE);
        if (!account.isEnabled() || account.getPasswordHash() == null || !verifyPassword(password, account.getPasswordHash())) {
            throw new ResponseStatusException(HttpStatus.UNAUTHORIZED, "用户名或密码错误");
        }
        account.setLastLoginAt(LocalDateTime.now());
        accountRepo.save(account);
        return createSession(account,request);
    }

    public Optional<Account> authenticate(HttpServletRequest request) {
        return authenticateToken(extractToken(request));
    }

    public Optional<Account> authenticateToken(String token) {
        if (token == null || token.isBlank()) return Optional.empty();
        Optional<AuthSession> sessionOpt = sessionRepo.findByTokenHash(hashToken(token));
        if (sessionOpt.isEmpty()) return Optional.empty();

        AuthSession session = sessionOpt.get();
        if (session.isRevoked() || session.getExpiresAt() == null || session.getExpiresAt().isBefore(LocalDateTime.now())) {
            return Optional.empty();
        }
        // Always read account status from the database. A cache cannot delay account disablement.
        // Do not save a stale session here: it could overwrite a concurrent revocation.
        Optional<Account> account=accountRepo.findById(session.getAccountId()).filter(Account::isEnabled);
        if(!org.springframework.transaction.support.TransactionSynchronizationManager.isActualTransactionActive()
            && account.isPresent() && (session.getLastSeenAt()==null || session.getLastSeenAt().isBefore(LocalDateTime.now().minusMinutes(5))))
            sessionRepo.touchActiveSession(session.getId(),LocalDateTime.now());
        return account;
    }

    @Transactional
    public void logout(HttpServletRequest request) {
        String token = extractToken(request);
        if (token == null || token.isBlank()) return;
        sessionRepo.findByTokenHash(hashToken(token)).ifPresent(session -> {
            AuthSession locked=sessionRepo.findLockedForAccount(session.getId(),session.getAccountId()).orElseThrow();
            entityManager.refresh(locked,jakarta.persistence.LockModeType.PESSIMISTIC_WRITE);
            locked.setRevoked(true);
            sessionRepo.save(locked);
        });
    }

    public Account requireAccount(HttpServletRequest request) {
        return authenticate(request).orElseThrow(() -> new ResponseStatusException(HttpStatus.UNAUTHORIZED, "未登录或会话已过期"));
    }

    @Transactional
    public void changePassword(String accountId, String currentPassword, String newPassword) {
        Account account = lockedEnabledAccount(accountId);
        if (!verifyPassword(currentPassword, account.getPasswordHash())) throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "当前密码不正确");
        replacePassword(account, newPassword);
        audit.recordAccount(accountId,accountId,"password.changed",java.util.Map.of());
    }

    @Transactional
    public void revokeSessions(String accountId) {
        lockedEnabledAccount(accountId);
        sessionRepo.revokeAllForAccount(accountId);
        audit.recordAccount(accountId,accountId,"sessions.revoked",java.util.Map.of());
    }

    @Transactional
    public void deactivate(String accountId, String currentPassword) {
        Account account = lockedEnabledAccount(accountId);
        if (!verifyPassword(currentPassword, account.getPasswordHash())) throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "当前密码不正确");
        deactivateAccount(account);
        audit.recordAccount(accountId,accountId,"account.deactivated",java.util.Map.of());
    }

    @Transactional
    public void administratorDeactivate(String actorId, String accountId) {
        workspaceAccess.requirePlatformAdmin(actorId);
        deactivateAccount(lockedEnabledAccount(accountId));
        audit.recordAccount(accountId,actorId,"account.deactivated.by.administrator",java.util.Map.of());
    }

    private void deactivateAccount(Account account) {
        if ("ADMIN".equals(account.getRole()))
            throw new ResponseStatusException(HttpStatus.CONFLICT, "平台管理员不能通过普通账户停用流程停用");
        workspaceAccess.assertCanDeactivate(account.getId());
        account.setEnabled(false);
        account.setDisabledAt(LocalDateTime.now());
        accountRepo.save(account);
        sessionRepo.revokeAllForAccount(account.getId());
        invalidateResets(account.getId());
    }

    /** Public recovery intake: no token or account-existence signal leaves this method. */
    @Transactional
    public void requestPasswordReset(String username) {
        accountRepo.findByUsernameIgnoreCase(normalizeUsername(username)).filter(Account::isEnabled).ifPresent(account -> {
            accountRepo.findLockedById(account.getId()).orElseThrow();
            if (resetRepo.findByAccountIdAndStatus(account.getId(), "REQUESTED").isEmpty()) {
                PasswordReset reset = new PasswordReset(); reset.setId(UUID.randomUUID().toString());
                reset.setAccountId(account.getId()); resetRepo.save(reset);
            }
        });
    }

    public List<PasswordReset> listResetRequests(String administratorId) {
        workspaceAccess.requirePlatformAdmin(administratorId);
        return resetRepo.findTop100ByStatusOrderByCreatedAtAsc("REQUESTED");
    }

    public record ResetCredential(String token, LocalDateTime expiresAt) {}

    /** Explicit, authenticated operator issuance; deliver only after verifying identity out of band. */
    @Transactional
    public ResetCredential issuePasswordReset(String administratorId, String accountId) {
        workspaceAccess.requirePlatformAdmin(administratorId);
        Account target = lockedEnabledAccount(accountId);
        if ("ADMIN".equals(target.getRole())) throw new ResponseStatusException(HttpStatus.FORBIDDEN, "平台管理员密码请通过受控运维流程恢复");
        invalidateResets(accountId);
        String token = newToken();
        PasswordReset reset = new PasswordReset(); reset.setId(UUID.randomUUID().toString());
        reset.setAccountId(accountId); reset.setTokenHash(hashToken(token)); reset.setStatus("ISSUED");
        reset.setIssuedBy(administratorId); reset.setExpiresAt(LocalDateTime.now().plusMinutes(30));
        resetRepo.save(reset);
        audit.recordAccount(accountId,administratorId,"password.reset.issued",java.util.Map.of());
        return new ResetCredential(token, reset.getExpiresAt());
    }

    @Transactional
    public void resetPassword(String token, String newPassword) {
        validatePassword(newPassword);
        if (token == null || token.isBlank()) throw invalidReset();
        PasswordReset reset = resetRepo.findLockedByTokenHash(hashToken(token)).orElseThrow(AuthService::invalidReset);
        if (!"ISSUED".equals(reset.getStatus()) || reset.getExpiresAt() == null || !reset.getExpiresAt().isAfter(LocalDateTime.now())) throw invalidReset();
        Account account = lockedEnabledAccount(reset.getAccountId());
        reset.setStatus("USED"); resetRepo.save(reset);
        replacePassword(account, newPassword);
        audit.recordAccount(account.getId(),account.getId(),"password.reset.used",java.util.Map.of());
    }

    @Transactional
    public void bootstrapAdministrator(String username, String password, String name) {
        String normalized = normalizeUsername(username); validateUsername(normalized); validatePassword(password);
        Optional<Account> existing = accountRepo.findByUsernameIgnoreCase(normalized);
        if (existing.isPresent()) {
            if (!existing.get().isEnabled() || !"ADMIN".equals(existing.get().getRole()))
                throw new IllegalStateException("管理员初始化拒绝提升已有普通账户；请使用专用的新用户名");
            return; // Never reset an existing administrator's password on startup.
        }
        Account account = new Account(); account.setId(UUID.randomUUID().toString());
        account.setUsername(normalized); account.setName(validateDisplayName(name, "平台管理员"));
        account.setRole("ADMIN"); account.setPasswordHash(hashPassword(password)); accountRepo.save(account);
        workspaceAccess.createPersonal(account.getId(), account.getName() + "的个人组织");
    }

    public record SessionView(String id,String deviceName,String userAgent,String remoteAddress,LocalDateTime createdAt,
                              LocalDateTime lastSeenAt,LocalDateTime expiresAt,boolean revoked,boolean current) {}
    @Transactional(readOnly=true)
    public List<SessionView> listSessions(HttpServletRequest request) {
        Account account=requireAccount(request);
        String currentHash=hashToken(extractToken(request));
        return sessionRepo.findByAccountIdOrderByCreatedAtDesc(account.getId()).stream().limit(100)
            .map(s -> new SessionView(s.getId(),s.getDeviceName(),s.getUserAgent(),s.getRemoteAddress(),s.getCreatedAt(),s.getLastSeenAt(),s.getExpiresAt(),s.isRevoked(),currentHash.equals(s.getTokenHash()))).toList();
    }
    @Transactional
    public boolean revokeSession(HttpServletRequest request,String sessionId) {
        Account account=requireAccount(request);
        AuthSession session=sessionRepo.findLockedForAccount(sessionId,account.getId())
            .orElseThrow(() -> new ResponseStatusException(HttpStatus.NOT_FOUND,"设备会话不存在"));
        session.setRevoked(true);sessionRepo.save(session);
        audit.recordAccount(account.getId(),account.getId(),"session.revoked",java.util.Map.of("sessionId",sessionId));
        return hashToken(extractToken(request)).equals(session.getTokenHash());
    }
    @Transactional
    public void reauthenticate(HttpServletRequest request,String password) {
        Account account=requireAccount(request);
        account=lockedEnabledAccount(account.getId());
        if(!verifyPassword(password,account.getPasswordHash())) throw new ResponseStatusException(HttpStatus.UNAUTHORIZED,"密码不正确");
        AuthSession hint=sessionRepo.findByTokenHash(hashToken(extractToken(request))).orElseThrow(() -> new ResponseStatusException(HttpStatus.UNAUTHORIZED));
        AuthSession session=sessionRepo.findLockedForAccount(hint.getId(),account.getId()).orElseThrow(() -> new ResponseStatusException(HttpStatus.UNAUTHORIZED));
        entityManager.refresh(session,jakarta.persistence.LockModeType.PESSIMISTIC_WRITE);
        if(session.isRevoked() || !session.getExpiresAt().isAfter(LocalDateTime.now())) throw new ResponseStatusException(HttpStatus.UNAUTHORIZED,"会话已失效");
        session.setReauthenticatedAt(LocalDateTime.now());sessionRepo.save(session);
        audit.recordAccount(account.getId(),account.getId(),"session.reauthenticated",java.util.Map.of("sessionId",session.getId()));
    }
    public Account requireRecentAuthentication(HttpServletRequest request) {
        Account account=requireAccount(request);
        AuthSession session=sessionRepo.findByTokenHash(hashToken(extractToken(request))).orElseThrow(() -> new ResponseStatusException(HttpStatus.UNAUTHORIZED));
        if(session.isRevoked() || !session.getExpiresAt().isAfter(LocalDateTime.now()) || session.getReauthenticatedAt()==null
            || session.getReauthenticatedAt().isBefore(LocalDateTime.now().minusMinutes(5)))
            throw new ResponseStatusException(HttpStatus.FORBIDDEN,"请先再次验证密码，再执行敏感操作");
        return account;
    }
    @Transactional
    public void administratorRestore(String actorId,String accountId,String reason) {
        workspaceAccess.requirePlatformAdmin(actorId);
        if(reason==null || reason.isBlank() || reason.length()>500) throw new ResponseStatusException(HttpStatus.BAD_REQUEST,"恢复账户需填写 1–500 字的身份核验说明");
        Account account=accountRepo.findLockedById(accountId).orElseThrow(() -> new ResponseStatusException(HttpStatus.NOT_FOUND,"账户不存在"));
        if("ADMIN".equals(account.getRole())) throw new ResponseStatusException(HttpStatus.FORBIDDEN,"平台管理员需通过受控运维流程恢复");
        if(account.isEnabled()) return;
        account.setEnabled(true);account.setRestoredAt(LocalDateTime.now());accountRepo.save(account);
        sessionRepo.revokeAllForAccount(accountId);invalidateResets(accountId);
        audit.recordAccount(accountId,actorId,"account.restored",java.util.Map.of("reason",reason));
    }
    public record RecoveryAccount(String id,String username,String name,boolean enabled,LocalDateTime disabledAt,LocalDateTime restoredAt) {}
    @Transactional(readOnly=true)
    public List<RecoveryAccount> findRecoveryAccount(String actorId,String username) {
        workspaceAccess.requirePlatformAdmin(actorId);
        return accountRepo.findByUsernameIgnoreCase(normalizeUsername(username)).stream()
            .map(a -> new RecoveryAccount(a.getId(),a.getUsername(),a.getName(),a.isEnabled(),a.getDisabledAt(),a.getRestoredAt())).toList();
    }
    private static String safeMetadata(String value,int limit) {
        if(value==null) return null;String clean=value.replaceAll("[\\p{Cntrl}]", " ").trim();
        return clean.substring(0,Math.min(limit,clean.length()));
    }

    private Account lockedEnabledAccount(String accountId) {
        Account account=accountRepo.findLockedById(accountId)
            .orElseThrow(() -> new ResponseStatusException(HttpStatus.UNAUTHORIZED,"账户不可用"));
        // A prior authentication lookup may already have attached this entity. Row locks
        // alone do not refresh the first-level cache after waiting for another writer.
        entityManager.refresh(account,jakarta.persistence.LockModeType.PESSIMISTIC_WRITE);
        if(!account.isEnabled()) throw new ResponseStatusException(HttpStatus.UNAUTHORIZED,"账户不可用");
        return account;
    }
    private void replacePassword(Account account, String password) {
        validatePassword(password); account.setPasswordHash(hashPassword(password)); accountRepo.save(account);
        sessionRepo.revokeAllForAccount(account.getId()); invalidateResets(account.getId());
    }
    private void invalidateResets(String accountId) {
        for (String state : List.of("REQUESTED", "ISSUED")) {
            for (PasswordReset reset : resetRepo.findByAccountIdAndStatus(accountId, state)) {
                reset.setStatus("REVOKED"); resetRepo.save(reset);
            }
        }
    }
    private static ResponseStatusException invalidReset() { return new ResponseStatusException(HttpStatus.BAD_REQUEST, "重置凭证无效、已使用或已过期"); }

    public String extractToken(HttpServletRequest request) {
        String header = request.getHeader("Authorization");
        if (header != null && header.startsWith("Bearer ")) {
            return header.substring("Bearer ".length()).trim();
        }
        String token = request.getHeader("X-Auth-Token");
        return token == null ? null : token.trim();
    }

    private AuthResult createSession(Account account, HttpServletRequest request) {
        String token = newToken();
        LocalDateTime expiresAt = LocalDateTime.now().plusDays(Math.max(1, sessionDays));

        AuthSession session = new AuthSession();
        session.setId(UUID.randomUUID().toString());
        session.setAccountId(account.getId());
        session.setTokenHash(hashToken(token));
        session.setExpiresAt(expiresAt);
        if(request!=null) {
            session.setUserAgent(safeMetadata(request.getHeader("User-Agent"),512));
            session.setDeviceName(safeMetadata(request.getHeader("X-Device-Name"),200));
            session.setRemoteAddress(safeMetadata(request.getRemoteAddr(),100));
        }
        sessionRepo.save(session);

        return new AuthResult(account, token, expiresAt);
    }

    private String normalizeUsername(String username) {
        return username == null ? "" : username.trim().toLowerCase(Locale.ROOT);
    }

    private void validateUsername(String username) {
        if (!username.matches("[a-z0-9_\\-.]{3,32}")) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "用户名需为 3-32 位，只能包含字母、数字、下划线、短横线或点");
        }
    }

    private void validatePassword(String password) {
        if (password == null || password.length() < 10 || password.length() > 128) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "密码长度需为 10-128 位");
        }
    }

    private String validateDisplayName(String name, String fallback) {
        String result = name == null || name.isBlank() ? fallback : name.trim();
        if (result.length() > 80) throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "姓名最多 80 个字符");
        return result;
    }

    private String hashPassword(String password) {
        try {
            byte[] salt = new byte[16];
            random.nextBytes(salt);
            byte[] hash = pbkdf2(password.toCharArray(), salt);
            return "pbkdf2$" + Base64.getEncoder().encodeToString(salt)
                + "$" + Base64.getEncoder().encodeToString(hash);
        } catch (Exception e) {
            throw new RuntimeException("密码加密失败", e);
        }
    }

    private boolean verifyPassword(String password, String stored) {
        try {
            String[] parts = stored.split("\\$");
            if (parts.length != 3 || !"pbkdf2".equals(parts[0])) return false;
            byte[] salt = Base64.getDecoder().decode(parts[1]);
            byte[] expected = Base64.getDecoder().decode(parts[2]);
            byte[] actual = pbkdf2(password.toCharArray(), salt);
            return MessageDigest.isEqual(expected, actual);
        } catch (Exception e) {
            return false;
        }
    }

    private byte[] pbkdf2(char[] password, byte[] salt) throws Exception {
        PBEKeySpec spec = new PBEKeySpec(password, salt, 120_000, 256);
        return SecretKeyFactory.getInstance("PBKDF2WithHmacSHA256").generateSecret(spec).getEncoded();
    }

    private String newToken() {
        byte[] bytes = new byte[32];
        random.nextBytes(bytes);
        return Base64.getUrlEncoder().withoutPadding().encodeToString(bytes);
    }

    private String hashToken(String token) {
        try {
            byte[] digest = MessageDigest.getInstance("SHA-256").digest(token.getBytes(java.nio.charset.StandardCharsets.UTF_8));
            return Base64.getUrlEncoder().withoutPadding().encodeToString(digest);
        } catch (Exception e) {
            throw new RuntimeException("Token 处理失败", e);
        }
    }
}
