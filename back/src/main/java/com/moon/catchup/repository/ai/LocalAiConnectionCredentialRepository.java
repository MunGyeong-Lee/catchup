package com.moon.catchup.repository.ai;

import com.moon.catchup.common.security.CurrentUser;
import com.moon.catchup.domain.ai.AiAccountIdentityVo;
import com.moon.catchup.domain.ai.AiConnectionCredentialsVo;
import com.moon.catchup.domain.ai.AiConnectionCredentialsVo.State;
import com.moon.catchup.domain.ai.AiInstallationConnectionVo;
import java.io.IOException;
import java.io.InputStream;
import java.nio.channels.Channels;
import java.nio.channels.ClosedByInterruptException;
import java.nio.channels.FileChannel;
import java.nio.channels.FileLock;
import java.nio.channels.FileLockInterruptionException;
import java.nio.channels.OverlappingFileLockException;
import java.nio.charset.StandardCharsets;
import java.nio.file.FileAlreadyExistsException;
import java.nio.file.Files;
import java.nio.file.LinkOption;
import java.nio.file.NoSuchFileException;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.nio.file.StandardOpenOption;
import java.nio.file.attribute.PosixFileAttributes;
import java.nio.file.attribute.PosixFilePermission;
import java.nio.file.attribute.PosixFilePermissions;
import java.nio.file.attribute.UserPrincipal;
import java.time.Instant;
import java.util.List;
import java.util.Optional;
import java.util.stream.Stream;
import java.util.Properties;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.locks.ReentrantLock;
import java.util.stream.IntStream;
import org.springframework.stereotype.Repository;

/**
 * 로그인한 사용자마다 별도 디렉터리에 ChatGPT 자격을 저장한다.
 *
 * <p>앱의 기본 저장소는 인증된 계정 UUID만 경로로 사용한다. 이전 설치의 연결 파일은 읽거나
 * 이전하지 않는다. 잠금 획득 시 정한 디렉터리를 비동기 콜백에서 설치 저장을 마칠 때까지 유지한다.
 *
 * <p>macOS와 Linux의 POSIX 권한으로 새 디렉터리는 0700, 파일은 생성 시점부터
 * 0600을 적용한다. 기존 파일의 유형, 소유자, 권한이 다르거나 POSIX 권한과
 * 같은 디렉터리에서의 원자 교체를 지원하지 않으면 저장소 오류로 처리한다.
 * 자격 파일과 별도의 잠금 파일은 교체나 삭제 없이 유지해 프로세스 간 같은
 * 잠금을 사용한다.
 */
@Repository
public class LocalAiConnectionCredentialRepository implements AiConnectionCredentialRepository {
    private static final Set<PosixFilePermission> DIRECTORY_PERMISSIONS = PosixFilePermissions.fromString("rwx------");
    private static final Set<PosixFilePermission> FILE_PERMISSIONS = PosixFilePermissions.fromString("rw-------");
    private static final String INSTALLATION_FILE = "installation";
    private static final boolean MAC_OS = "Mac OS X".equals(System.getProperty("os.name"));
    private static final ReentrantLock[] PROCESS_LOCKS = IntStream.range(0, 64)
            .mapToObj(index -> new ReentrantLock()).toArray(ReentrantLock[]::new);
    private static final Set<Path> LOCKED_INSTALLATIONS = ConcurrentHashMap.newKeySet();

    private final Path directory;
    private final Path existingParent;
    private final UUID userId;
    private final boolean requireUser;

    /**
     * 로컬 AI 로그인 작업이 설치 잠금을 보유 중인지 확인한다.
     * @param userId 탈퇴 계정
     * @return 진행 중인 설치 관리 작업 여부
     */
    @Override
    public boolean isManaging(UUID userId) {
        return LOCKED_INSTALLATIONS.contains(this.directory.resolve("users").resolve(userId.toString()));
    }

    /**
     * 탈퇴 커밋 후 해당 UUID 디렉터리의 보호된 인증 파일만 제거한다.
     * @param userId 삭제가 확정된 계정
     * @throws IOException 경로 검증 또는 삭제 실패 시 재시도하도록 전파
     */
    @Override
    public void deleteCredentials(UUID userId) throws IOException {
        Path path = this.directory.resolve("users").resolve(userId.toString());
        LocalAiConnectionCredentialRepository account =
                new LocalAiConnectionCredentialRepository(path, this.existingParent, userId, true);
        UserPrincipal owner;
        try {
            owner = account.prepareDirectory(false);
        } catch (NoSuchFileException absent) {
            return;
        }
        try (LockedInstallation lock = account.lockInstallation().orElseThrow();
                Stream<Path> files = Files.list(path)) {
            List<Path> fileList = files.toList();
            for (Path file : fileList) {
                checkPermissions(file, owner, false);
                if (!file.getFileName().toString().matches("(installation|[0-9a-f-]{36})[.](properties|pending|lock)")) {
                    throw storageFailure();
                }
            }
            for (Path file : fileList) Files.deleteIfExists(file);
        }
        Files.deleteIfExists(path);
    }

    /** 현재 OS 사용자의 기본 자격 저장 경로를 사용한다. */
    public LocalAiConnectionCredentialRepository() {
        this(Path.of(System.getProperty("user.home"), ".config", "catchup", "ai", "connections"),
                Path.of(System.getProperty("user.home")), null, true);
    }

    /**
     * 독립적으로 주입한 전용 경로를 사용한다. 로그인 계정이 있으면 그 아래에서 다시 분리한다.
     *
     * @param directory 이미 존재하는 사용자 소유 디렉터리의 하위 자격 저장 경로
     */
    public LocalAiConnectionCredentialRepository(Path directory) {
        this(directory, directory.toAbsolutePath().normalize().getParent(), null, false);
    }

    private LocalAiConnectionCredentialRepository(Path directory, Path existingParent, UUID userId, boolean requireUser) {
        this.userId = userId;
        this.requireUser = requireUser;
        this.directory = directory.toAbsolutePath().normalize();
        this.existingParent = existingParent.toAbsolutePath().normalize();
    }

    /**
     * 인증된 계정에 속하는 저장 경로를 고정한다. 경로가 지정되지 않은 앱은 계정 없이는 접근할 수 없다.
     * @return 이번 읽기 또는 잠금에서만 사용할 저장소
     */
    private LocalAiConnectionCredentialRepository current() {
        UUID account = CurrentUser.id();
        if (account == null) {
            if (this.requireUser) throw storageFailure();
            return this;
        }
        return new LocalAiConnectionCredentialRepository(this.directory.resolve("users").resolve(account.toString()),
                this.existingParent, account, true);
    }

    /**
     * 파일이 다른 계정에서 복사된 경우 연결을 거부한다.
     * @param ownerId 파일 안에 저장된 소유자
     */
    private void verifyOwner(UUID ownerId) {
        if (this.userId != null && !this.userId.equals(ownerId)) throw storageFailure();
    }

    /** {@inheritDoc} */
    @Override
    public <T> T withLock(UUID connectionId, LockedOperation<T> operation) throws InterruptedException {
        return this.current().lockConnection(connectionId, operation);
    }

    private <T> T lockConnection(UUID connectionId, LockedOperation<T> operation) throws InterruptedException {
        ReentrantLock processLock = PROCESS_LOCKS[Math.floorMod(connectionId.hashCode(), PROCESS_LOCKS.length)];
        processLock.lockInterruptibly();
        try {
            UserPrincipal owner = this.prepareDirectory(true);
            try (FileChannel channel = this.openLock(connectionId.toString(), owner);
                    FileLock fileLock = channel.lock()) {
                FileConnection connection = new FileConnection(connectionId, owner, fileLock);
                connection.removePendingWrite();
                return operation.run(connection);
            }
        } catch (FileLockInterruptionException | ClosedByInterruptException e) {
            throw new InterruptedException("ChatGPT credential storage was interrupted.");
        } catch (IOException | UnsupportedOperationException | SecurityException e) {
            throw storageFailure();
        } finally {
            processLock.unlock();
        }
    }

    /** {@inheritDoc} */
    @Override
    public Optional<AiInstallationConnectionVo> loadInstallation() {
        if (this.requireUser && CurrentUser.id() == null) return Optional.empty();
        try {
            LocalAiConnectionCredentialRepository scoped = this.current();
            return scoped.readInstallation(scoped.prepareDirectory(false));
        } catch (NoSuchFileException e) {
            return Optional.empty();
        } catch (IOException | RuntimeException e) {
            throw storageFailure();
        }
    }

    /** {@inheritDoc} */
    @Override
    public Optional<AiConnectionCredentialsVo> loadConnection(UUID connectionId) {
        if (this.requireUser && CurrentUser.id() == null) return Optional.empty();
        try {
            LocalAiConnectionCredentialRepository scoped = this.current();
            return scoped.readConnection(connectionId, scoped.prepareDirectory(false));
        } catch (NoSuchFileException e) {
            return Optional.empty();
        } catch (IOException | RuntimeException e) {
            throw storageFailure();
        }
    }

    /** {@inheritDoc} */
    @Override
    public Optional<LockedInstallation> tryLockInstallation() {
        return this.current().lockInstallation();
    }

    private Optional<LockedInstallation> lockInstallation() {
        if (!LOCKED_INSTALLATIONS.add(this.directory)) {
            return Optional.empty();
        }
        boolean handedOff = false;
        try {
            UserPrincipal owner = this.prepareDirectory(true);
            FileChannel channel = this.openLock(INSTALLATION_FILE, owner);
            boolean acquired = false;
            try {
                FileLock fileLock = channel.tryLock();
                if (fileLock == null) {
                    return Optional.empty();
                }
                removePendingWrite(this.directory.resolve(INSTALLATION_FILE + ".pending"), owner);
                acquired = true;
                handedOff = true;
                return Optional.of(new FileInstallation(owner, channel, fileLock));
            } catch (OverlappingFileLockException e) {
                return Optional.empty();
            } finally {
                if (!acquired) {
                    channel.close();
                }
            }
        } catch (IOException | UnsupportedOperationException | SecurityException e) {
            throw storageFailure();
        } finally {
            if (!handedOff) {
                LOCKED_INSTALLATIONS.remove(this.directory);
            }
        }
    }

    private UserPrincipal prepareDirectory(boolean create) throws IOException {
        UserPrincipal owner = this.directory.getFileSystem().getUserPrincipalLookupService()
                .lookupPrincipalByName(System.getProperty("user.name"));
        this.checkDirectoryTree(this.directory, owner, create);
        checkPermissions(this.directory, owner, true);
        return owner;
    }

    private FileChannel openLock(String name, UserPrincipal owner) throws IOException {
        Path lockPath = this.directory.resolve(name + ".lock");
        try {
            Files.createFile(lockPath, PosixFilePermissions.asFileAttribute(FILE_PERMISSIONS));
        } catch (FileAlreadyExistsException e) {
            // 기존 잠금 파일의 유형, 소유자, 권한을 아래에서 확인한다.
        }
        checkPermissions(lockPath, owner, false);
        return FileChannel.open(lockPath, StandardOpenOption.WRITE, LinkOption.NOFOLLOW_LINKS);
    }

    private void checkDirectoryTree(Path path, UserPrincipal owner, boolean create) throws IOException {
        boolean isExistingParent = this.existingParent.equals(path);
        if (!isExistingParent) {
            this.checkDirectoryTree(path.getParent(), owner, create);
        }
        try {
            PosixFileAttributes attributes = Files.readAttributes(path, PosixFileAttributes.class, LinkOption.NOFOLLOW_LINKS);
            Set<PosixFilePermission> permissions = attributes.permissions();
            if (!attributes.isDirectory() || !owner.equals(attributes.owner())
                    || permissions.contains(PosixFilePermission.GROUP_WRITE)
                    || permissions.contains(PosixFilePermission.OTHERS_WRITE)) {
                throw storageFailure();
            }
            checkMacAcl(path);
        } catch (NoSuchFileException e) {
            if (isExistingParent) {
                throw storageFailure();
            }
            if (!create) {
                throw e;
            }
            try {
                Files.createDirectory(path, PosixFilePermissions.asFileAttribute(DIRECTORY_PERMISSIONS));
                checkPermissions(path, owner, true);
            } catch (FileAlreadyExistsException concurrentCreation) {
                checkPermissions(path, owner, true);
            }
        }
    }

    private static void checkPermissions(Path path, UserPrincipal owner, boolean directory) throws IOException {
        PosixFileAttributes attributes = Files.readAttributes(path, PosixFileAttributes.class, LinkOption.NOFOLLOW_LINKS);
        boolean expectedType = directory ? attributes.isDirectory() : attributes.isRegularFile();
        Set<PosixFilePermission> expectedPermissions = directory ? DIRECTORY_PERMISSIONS : FILE_PERMISSIONS;
        if (!expectedType || !owner.equals(attributes.owner()) || !expectedPermissions.equals(attributes.permissions())) {
            throw storageFailure();
        }
        checkMacAcl(path);
    }

    /**
     * macOS의 ACL에서 POSIX 모드와 별도로 권한을 부여하는 항목을 거부한다.
     */
    private static void checkMacAcl(Path path) throws IOException {
        if (!MAC_OS) {
            return;
        }
        ProcessBuilder command = new ProcessBuilder("/bin/ls", "-lde", "-q", path.toString());
        command.environment().put("LC_ALL", "C");
        Process process = command.redirectError(ProcessBuilder.Redirect.DISCARD).start();
        try (InputStream output = process.getInputStream()) {
            if (!process.waitFor(2, TimeUnit.SECONDS) || process.exitValue() != 0) {
                throw storageFailure();
            }
            String listing = new String(output.readAllBytes(), StandardCharsets.UTF_8);
            if (listing.isBlank() || listing.lines().skip(1).anyMatch(line -> !line.matches("\\s*\\d+: \\S+ deny .+"))) {
                throw storageFailure();
            }
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new ClosedByInterruptException();
        } finally {
            process.destroyForcibly();
        }
    }

    private static IllegalStateException storageFailure() {
        return new IllegalStateException("ChatGPT protected credential storage is unavailable.");
    }

    private Optional<Properties> readProperties(String name, UserPrincipal owner) throws IOException {
        Path path = this.directory.resolve(name + ".properties");
        try {
            checkPermissions(path, owner, false);
        } catch (NoSuchFileException e) {
            return Optional.empty();
        }
        try (InputStream input = Files.newInputStream(path, LinkOption.NOFOLLOW_LINKS)) {
            Properties properties = new Properties();
            properties.load(input);
            return Optional.of(properties);
        }
    }

    private Optional<AiInstallationConnectionVo> readInstallation(UserPrincipal owner) throws IOException {
        return this.readProperties(INSTALLATION_FILE, owner).map(properties -> {
            String connectionId = properties.getProperty("connectionId");
            UUID ownerId = UUID.fromString(properties.getProperty("localUserId"));
            this.verifyOwner(ownerId);
            return AiInstallationConnectionVo.of(ownerId, connectionId == null ? null : UUID.fromString(connectionId));
        });
    }

    private Optional<AiConnectionCredentialsVo> readConnection(UUID connectionId, UserPrincipal owner)
            throws IOException {
        return this.readProperties(connectionId.toString(), owner).map(properties -> {
            AiAccountIdentityVo identity = AiAccountIdentityVo.of(connectionId,
                    UUID.fromString(properties.getProperty("localUserId")), properties.getProperty("issuer"),
                    properties.getProperty("subject"), properties.getProperty("clientId"));
            this.verifyOwner(identity.getLocalUserId());
            State state = State.valueOf(properties.getProperty("state"));
            if (state != State.ACTIVE) {
                return AiConnectionCredentialsVo.withoutTokens(identity, state);
            }
            String scope = properties.getProperty("scope");
            Set<String> scopes = scope.isEmpty() ? Set.of() : Set.of(scope.split(" "));
            return AiConnectionCredentialsVo.of(identity, properties.getProperty("accessToken"),
                    properties.getProperty("refreshToken"), properties.getProperty("idToken"),
                    Instant.parse(properties.getProperty("expiresAt")), scopes);
        });
    }

    private void writeProperties(String name, UserPrincipal owner, Properties properties) throws IOException {
        Path path = this.directory.resolve(name + ".properties");
        Path pendingPath = this.directory.resolve(name + ".pending");
        try {
            checkPermissions(path, owner, false);
        } catch (NoSuchFileException e) {
            // 첫 등록 시에는 교체할 파일이 없다.
        }
        Files.createFile(pendingPath, PosixFilePermissions.asFileAttribute(FILE_PERMISSIONS));
        try {
            checkPermissions(pendingPath, owner, false);
            try (FileChannel channel = FileChannel.open(pendingPath, StandardOpenOption.WRITE, LinkOption.NOFOLLOW_LINKS)) {
                properties.store(Channels.newOutputStream(channel), null);
                channel.force(true);
            }
            Files.move(pendingPath, path, StandardCopyOption.ATOMIC_MOVE, StandardCopyOption.REPLACE_EXISTING);
        } finally {
            Files.deleteIfExists(pendingPath);
        }
    }

    private static void removePendingWrite(Path pendingPath, UserPrincipal owner) throws IOException {
        try {
            checkPermissions(pendingPath, owner, false);
        } catch (NoSuchFileException e) {
            return;
        }
        Files.delete(pendingPath);
    }

    private final class FileInstallation implements LockedInstallation {
        private final UserPrincipal owner;
        private final FileChannel channel;
        private final FileLock fileLock;
        private boolean closed;

        private FileInstallation(UserPrincipal owner, FileChannel channel, FileLock fileLock) {
            this.owner = owner;
            this.channel = channel;
            this.fileLock = fileLock;
        }

        @Override
        public AiInstallationConnectionVo getOrCreate() {
            this.checkLock();
            try {
                return LocalAiConnectionCredentialRepository.this.readInstallation(this.owner).orElseGet(() -> {
                    UUID account = LocalAiConnectionCredentialRepository.this.userId;
                    AiInstallationConnectionVo installation = AiInstallationConnectionVo.of(
                            account == null ? UUID.randomUUID() : account, null);
                    this.write(installation);
                    return installation;
                });
            } catch (IOException | RuntimeException e) {
                throw storageFailure();
            }
        }

        @Override
        public void save(AiInstallationConnectionVo installation) {
            if (!this.getOrCreate().getLocalUserId().equals(installation.getLocalUserId())) {
                throw storageFailure();
            }
            this.write(installation);
        }

        private void write(AiInstallationConnectionVo installation) {
            Properties properties = new Properties();
            properties.setProperty("localUserId", installation.getLocalUserId().toString());
            if (installation.getConnectionId() != null) {
                properties.setProperty("connectionId", installation.getConnectionId().toString());
            }
            try {
                LocalAiConnectionCredentialRepository.this.writeProperties(INSTALLATION_FILE, this.owner, properties);
            } catch (IOException e) {
                throw storageFailure();
            }
        }

        private void checkLock() {
            if (!this.fileLock.isValid()) {
                throw storageFailure();
            }
        }

        @Override
        public synchronized void close() {
            if (this.closed) return;
            this.closed = true;
            try {
                this.channel.close();
            } catch (IOException e) {
                throw storageFailure();
            } finally {
                LOCKED_INSTALLATIONS.remove(LocalAiConnectionCredentialRepository.this.directory);
            }
        }
    }

    private final class FileConnection implements LockedConnection {
        private final UUID connectionId;
        private final UserPrincipal owner;
        private final FileLock fileLock;

        private FileConnection(UUID connectionId, UserPrincipal owner, FileLock fileLock) {
            this.connectionId = connectionId;
            this.owner = owner;
            this.fileLock = fileLock;
        }

        @Override
        public Optional<AiConnectionCredentialsVo> load() {
            this.checkLock();
            try {
                return LocalAiConnectionCredentialRepository.this.readConnection(this.connectionId, this.owner);
            } catch (IOException | RuntimeException e) {
                throw storageFailure();
            }
        }

        @Override
        public void save(AiConnectionCredentialsVo credentials) {
            this.checkLock();
            LocalAiConnectionCredentialRepository.this.verifyOwner(credentials.getIdentity().getLocalUserId());
            if (!this.connectionId.equals(credentials.getIdentity().getConnectionId())) {
                throw new IllegalArgumentException("Credential connection ID does not match the locked connection.");
            }
            try {
                LocalAiConnectionCredentialRepository.this.writeProperties(this.connectionId.toString(), this.owner,
                        toProperties(credentials));
            } catch (IOException e) {
                throw storageFailure();
            }
        }

        /** {@inheritDoc} */
        @Override
        public void deleteRegistration() {
            this.checkLock();
            State state = this.load().orElseThrow(LocalAiConnectionCredentialRepository::storageFailure).getState();
            if (state != State.REVOKED && state != State.REVOCATION_UNCONFIRMED) {
                throw storageFailure();
            }
            try {
                Files.delete(LocalAiConnectionCredentialRepository.this.directory.resolve(this.connectionId + ".properties"));
            } catch (IOException e) {
                throw storageFailure();
            }
        }

        private void removePendingWrite() throws IOException {
            LocalAiConnectionCredentialRepository.removePendingWrite(
                    LocalAiConnectionCredentialRepository.this.directory.resolve(this.connectionId + ".pending"), this.owner);
        }

        private void checkLock() {
            if (!this.fileLock.isValid()) {
                throw storageFailure();
            }
        }

        private static Properties toProperties(AiConnectionCredentialsVo credentials) {
            AiAccountIdentityVo identity = credentials.getIdentity();
            Properties properties = new Properties();
            properties.setProperty("localUserId", identity.getLocalUserId().toString());
            properties.setProperty("issuer", identity.getIssuer());
            properties.setProperty("subject", identity.getSubject());
            properties.setProperty("clientId", identity.getClientId());
            properties.setProperty("state", credentials.getState().name());
            if (credentials.getState() == State.ACTIVE) {
                properties.setProperty("accessToken", credentials.getAccessToken());
                properties.setProperty("idToken", credentials.getIdToken());
                if (credentials.getRefreshToken() != null) {
                    properties.setProperty("refreshToken", credentials.getRefreshToken());
                }
                properties.setProperty("expiresAt", credentials.getExpiresAt().toString());
                properties.setProperty("scope", String.join(" ", credentials.getScopes()));
            }
            return properties;
        }
    }
}
