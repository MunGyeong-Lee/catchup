package com.moon.catchup.repository.ai;

import com.moon.catchup.domain.ai.AiConnectionCredentialsVo;
import com.moon.catchup.domain.ai.AiInstallationConnectionVo;
import java.io.IOException;
import java.util.Optional;
import java.util.UUID;

/** 계정 연결 자격을 저장하고 같은 등록의 갱신과 해제를 직렬화한다. */
public interface AiConnectionCredentialRepository {
    /** @return 해당 계정의 AI 연결 관리 작업 진행 여부 */
    public boolean isManaging(UUID userId);

    /** 탈퇴가 확정된 계정의 로컬 인증 파일을 제거한다. */
    public void deleteCredentials(UUID userId) throws IOException;


    /**
     * 로그인한 계정의 연결 파일을 읽는다. 대기 중인 쓰기와 경합하면 마지막으로 교체된 값을 읽는다.
     *
     * @return ChatGPT 연결을 시작한 적이 없으면 빈 값
     */
    public Optional<AiInstallationConnectionVo> loadInstallation();

    /**
     * 교체가 완료된 연결 자격을 읽는다. 갱신 또는 재인증의 원격 응답을 기다리지 않는다.
     *
     * @param connectionId 읽을 저장 연결 식별자
     * @return 등록이 없으면 빈 값
     */
    public Optional<AiConnectionCredentialsVo> loadConnection(UUID connectionId);

    /**
     * 설치 관리 작업을 즉시 잠근다.
     *
     * @return 다른 관리 작업이 진행 중이면 빈 값
     */
    public Optional<LockedInstallation> tryLockInstallation();

    /** 잠금을 획득한 계정의 연결 정보를 읽고 변경한다. */
    public interface LockedInstallation extends AutoCloseable {
        /**
         * 연결 정보가 없으면 현재 로그인 사용자의 식별자로 최초 등록한다.
         *
         * @return 계정 식별자와 현재 연결
         */
        public AiInstallationConnectionVo getOrCreate();

        /**
         * 현재 연결을 원자적으로 교체한다.
         *
         * @param installation 같은 로그인 사용자와 저장이 완료된 연결
         */
        public void save(AiInstallationConnectionVo installation);

        /** 다른 설치 관리 작업이 실행될 수 있도록 잠금을 해제한다. */
        @Override
        public void close();
    }

    /**
     * 다른 백엔드 프로세스를 포함해 같은 연결의 작업을 배타적으로 실행한다.
     *
     * @param connectionId 잠글 연결 식별자
     * @param operation 잠금 안에서 조회 및 저장할 작업
     * @param <T> 작업 결과 타입
     * @return 작업 결과
     * @throws InterruptedException 잠금 대기 또는 작업이 중단된 경우
     * @throws IllegalStateException 보호 저장소 또는 잠금을 사용할 수 없는 경우
     */
    public <T> T withLock(UUID connectionId, LockedOperation<T> operation) throws InterruptedException;

    /** 잠긴 연결의 자격을 다루는 작업이다. */
    @FunctionalInterface
    public interface LockedOperation<T> {
        /**
         * 연결의 배타적 접근이 보장되는 동안 작업을 실행한다.
         *
         * @param connection 잠금 범위 안에서만 사용할 저장 접근
         * @return 작업 결과
         * @throws InterruptedException 작업이 중단된 경우
         */
        public T run(LockedConnection connection) throws InterruptedException;
    }

    /** 단일 연결의 자격을 잠금 범위 안에서 읽고 교체한다. */
    public interface LockedConnection {
        /**
         * 현재 등록을 읽는다.
         *
         * @return 등록이 없으면 빈 값
         */
        public Optional<AiConnectionCredentialsVo> load();

        /**
         * 등록의 현재 값을 원자적으로 교체한다.
         *
         * @param credentials 잠긴 연결 식별자에 해당하는 등록
         */
        public void save(AiConnectionCredentialsVo credentials);

        /** 연결 잠금 안에서 토큰 폐기가 끝난 등록 파일을 제거한다. */
        public void deleteRegistration();
    }
}
