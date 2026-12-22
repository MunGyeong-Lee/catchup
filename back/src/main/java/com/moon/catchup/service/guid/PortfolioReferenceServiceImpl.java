package com.moon.catchup.service.guid;

import java.util.Arrays;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;

import com.moon.catchup.common.http.ApiException;
import com.moon.catchup.common.http.ErrorCode;
import com.moon.catchup.domain.guid.GuidEntity;
import com.moon.catchup.domain.guid.GuidType;
import com.moon.catchup.domain.guid.PortfolioOriginalVo;
import com.moon.catchup.domain.guid.PortfolioReferenceEntity;
import com.moon.catchup.domain.guid.PortfolioReferenceVo;
import com.moon.catchup.repository.guid.GuidRepository;
import com.moon.catchup.repository.guid.PortfolioReferenceRepository;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * 가이드 행의 잠금으로 첨부 추가·교체·삭제와 생성 입력 조회를 직렬화한다.
 *
 * <p>가이드 자체는 수정하지 않아 본문 저장의 기준 시각이 유지된다.
 */
@Service
@RequiredArgsConstructor
@Transactional(readOnly = true)
public class PortfolioReferenceServiceImpl implements PortfolioReferenceService {
    private final GuidRepository guidRepository;
    private final PortfolioReferenceRepository portfolioReferenceRepository;

    /** {@inheritDoc} */
    @Override
    public List<PortfolioReferenceVo> getReferences(long documentId) {
        requireGridGuide(this.guidRepository.findById(documentId));
        return this.portfolioReferenceRepository.getReferences(documentId);
    }

    /** {@inheritDoc} */
    @Override
    public PortfolioOriginalVo getOriginal(long documentId, UUID referenceId) {
        requireGridGuide(this.guidRepository.findById(documentId));
        return PortfolioOriginalVo.from(this.portfolioReferenceRepository.findByGuidIdAndReferenceId(documentId, referenceId)
                .orElseThrow(() -> new ApiException(ErrorCode.ATTACHMENT_NOT_FOUND)));
    }

    /** {@inheritDoc} */
    @Override
    @Transactional
    public PortfolioReferenceVo saveReference(long documentId, UUID referenceId, String fileName, byte[] original) {
        requireGridGuide(this.guidRepository.findById(documentId));
        PortfolioReferenceEntity attachment = PortfolioReferenceImages.prepare(documentId, fileName, original);
        requireGridGuide(this.guidRepository.findForUpdateByGuidId(documentId));
        if (referenceId != null) {
            this.deleteCurrent(documentId, referenceId);
        } else if (this.portfolioReferenceRepository.getReferenceIds(documentId).size() >= 5) {
            throw new ApiException(ErrorCode.VALIDATION_FAILED, Map.of("file", "파일은 최대 5개까지 첨부할 수 있습니다."));
        }
        return PortfolioReferenceVo.from(this.portfolioReferenceRepository.save(attachment));
    }

    /** {@inheritDoc} */
    @Override
    @Transactional
    public void deleteReference(long documentId, UUID referenceId) {
        requireGridGuide(this.guidRepository.findForUpdateByGuidId(documentId));
        this.deleteCurrent(documentId, referenceId);
    }

    /** {@inheritDoc} */
    @Override
    public List<UUID> getReferenceIds(long documentId) {
        requireGridGuide(this.guidRepository.findById(documentId));
        return List.copyOf(this.portfolioReferenceRepository.getReferenceIds(documentId));
    }

    /** {@inheritDoc} */
    @Override
    @Transactional
    public List<String> getAnalysisImages(long documentId, List<UUID> referenceIdList) {
        requireGridGuide(this.guidRepository.findForShareByGuidId(documentId));
        if (!this.portfolioReferenceRepository.getReferenceIds(documentId).equals(referenceIdList)) {
            throw new ApiException(ErrorCode.GUID_BODY_CONFLICT);
        }
        return this.portfolioReferenceRepository.getAnalysisImages(documentId).stream().flatMap(Arrays::stream).toList();
    }

    /**
     * 다른 문서의 파일 또는 이미 교체한 버전을 삭제하지 않는다.
     * @param documentId 잠근 가이드 식별자
     * @param referenceId 첨부 버전
     */
    private void deleteCurrent(long documentId, UUID referenceId) {
        if (this.portfolioReferenceRepository.deleteReference(documentId, referenceId) != 1) {
            throw new ApiException(ErrorCode.ATTACHMENT_NOT_FOUND);
        }
    }

    /**
     * 블록 기반 디자인을 지원하는 가이드인지 확인한다.
     * @param guid 조회 결과
     * @throws ApiException 문서가 삭제됐거나 자기소개서일 때
     */
    private static void requireGridGuide(Optional<GuidEntity> guid) {
        if (guid.orElseThrow(() -> new ApiException(ErrorCode.GUID_NOT_FOUND)).getGuidType() == GuidType.COVER_LETTER) {
            throw new ApiException(ErrorCode.VALIDATION_FAILED, Map.of("documentId", "이력서, 경력기술서, 포트폴리오에만 첨부할 수 있습니다."));
        }
    }
}
