package com.moon.catchup.service.source;

import java.util.List;
import java.util.Map;
import java.util.UUID;

import com.moon.catchup.domain.source.SourceEntity;
import com.moon.catchup.domain.source.SourceDetailsVo;
import com.moon.catchup.domain.source.SourceEditVo;
import com.moon.catchup.repository.source.SourceAttachmentRepository;
import com.moon.catchup.repository.source.SourceRepository;
import com.moon.catchup.common.http.ApiException;
import com.moon.catchup.common.http.ErrorCode;
import lombok.RequiredArgsConstructor;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Isolation;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.multipart.MultipartFile;

/** DB에서 소스와 첨부 메타데이터 변경을 관리하고, 삭제한 첨부의 S3 원본 정리를 커밋 후 작업으로 요청한다. */
@Service
@RequiredArgsConstructor
public class SourceManagementServiceImpl implements SourceManagementService {
    private final SourceServiceImpl sourceService;
    private final SourceRepository sourceRepository;
    private final SourceAttachmentRepository sourceAttachmentRepository;
    private final SourceAttachmentRegistrationServiceImpl attachmentRegistrationService;
    private final ApplicationEventPublisher applicationEventPublisher;

    /**
     * 수정 화면에 필요한 소스 입력과 첨부 메타데이터를 같은 DB 스냅샷에서 읽는다.
     *
     * @param id 소스 식별자
     * @return 수정용 소스 상세와 첨부파일 목록
     */
    @Override
    @Transactional(readOnly = true, isolation = Isolation.REPEATABLE_READ)
    public SourceEditVo get(long id) {
        SourceEntity source = this.sourceRepository.find(id, false)
                .orElseThrow(() -> new ApiException(ErrorCode.SOURCE_NOT_FOUND));
        return SourceEditVo.from(source, this.sourceAttachmentRepository.list(id));
    }

    /**
     * 검증한 입력과 최종 첨부 목록을 한 트랜잭션에서 저장한다.
     *
     * <p>요청 유형과 상세 전체를 먼저 검증하고, 소스를 잠근 뒤
     * {@link SourceServiceImpl#modify}의 저장 규칙을 적용한다.
     *
     * @param id 소스 식별자
     * @param type 저장할 소스 유형 코드
     * @param name 요청의 공통 소스 이름
     * @param details 유형별 상세 입력
     * @param attachmentIdList 저장 후 유지할 기존 첨부파일 식별자 목록
     * @return 저장된 소스 식별자
     */
    @Override
    @Transactional
    public long update(long id, String type, Object name, Map<String, Object> details, List<UUID> attachmentIdList) {
        SourceDetailsVo validated = this.sourceService.validate(type, name, details, !attachmentIdList.isEmpty());
        this.sourceService.lockForUpdate(id, validated.getType());
        this.sourceService.modify(id, validated, attachmentIdList, false);
        return id;
    }

    /**
     * 새 파일을 예약하는 업로드 흐름에서 소스 수정을 처리한다.
     *
     * <p>첨부 검증과 업로드 예약 및 확정은
     * {@link SourceAttachmentRegistrationServiceImpl#updateUpload}에 위임한다.
     *
     * @param id 소스 식별자
     * @param type 저장할 소스 유형 코드
     * @param name 요청의 공통 소스 이름
     * @param details 유형별 상세 입력
     * @param attachmentIdList 저장 후 유지할 기존 첨부파일 식별자 목록
     * @param requestId 재시도 시 재사용하는 업로드 요청 식별자
     * @param files 요청에 포함된 첨부파일 목록
     * @return 저장된 소스 식별자
     */
    @Override
    public long updateWithFiles(long id, String type, Object name, Map<String, Object> details, List<UUID> attachmentIdList,
                                UUID requestId, List<MultipartFile> files) {
        return this.attachmentRegistrationService.updateUpload(requestId, id, type, name, details, attachmentIdList, files);
    }

    /**
     * 소스를 잠그고 첨부 메타데이터와 소스를 같은 트랜잭션에서 삭제한다.
     *
     * <p>완료한 업로드 예약은 유지하고 삭제 대상 소스와의 연결만 해제한다.
     * DB 변경이 롤백되면 첨부 메타데이터와 원본을 유지한다. 커밋 후에는
     * {@link SourceAttachmentCleanup#afterCommit}에서 제거한 첨부의 원본 정리를 요청한다.
     * 원본 정리 실패는 확정된 DB 삭제에 영향을 주지 않는다.
     *
     * @param id 소스 식별자
     * @throws ApiException 소스가 존재하지 않는 경우
     */
    @Override
    @Transactional
    public void delete(long id) {
        this.sourceService.lock(id);
        List<String> removedKeys = this.sourceAttachmentRepository.removeAll(id);
        this.sourceAttachmentRepository.detachCompletedAttempts(id);
        this.sourceRepository.delete(id);
        if (!removedKeys.isEmpty()) this.applicationEventPublisher.publishEvent(new SourceAttachmentCleanup.Removed(removedKeys));
    }
}
