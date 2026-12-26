package com.moon.catchup.controller.guid;

import java.time.Instant;
import java.util.List;

import com.moon.catchup.common.http.ApiException;
import com.moon.catchup.common.http.ErrorCode;
import com.moon.catchup.common.http.PageResponse;
import com.moon.catchup.common.http.ResponseVo;
import com.moon.catchup.controller.guid.dto.GuidBodiesUpdateRequest;
import com.moon.catchup.controller.guid.dto.GuidBodiesUpdateResponse;
import com.moon.catchup.controller.guid.dto.GuidBodyUpdateRequest;
import com.moon.catchup.controller.guid.dto.GuidCreateRequest;
import com.moon.catchup.controller.guid.dto.GuidCreateResponse;
import com.moon.catchup.controller.guid.dto.GuidDesignRequest;
import com.moon.catchup.controller.guid.dto.GuidDetailsResponse;
import com.moon.catchup.controller.guid.dto.GuidListResponse;
import com.moon.catchup.controller.guid.dto.GuidUpdateRequest;
import com.moon.catchup.domain.guid.GuidBodyVo;
import com.moon.catchup.domain.guid.GuidDesignVo;
import com.moon.catchup.domain.template.TemplateLayoutType;
import com.moon.catchup.service.guid.GuidService;
import jakarta.validation.Valid;
import lombok.RequiredArgsConstructor;
import org.springframework.dao.OptimisticLockingFailureException;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PatchMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;

/** 가이드 등록, 목록·상세 조회, 수정과 삭제 HTTP 요청을 처리한다. */
@ConditionalOnProperty(name = "catchup.documents.enabled", havingValue = "false", matchIfMissing = true)
@RestController
@RequiredArgsConstructor
public class GuidController implements GuidDocs {
    private final GuidService guidService;

    /**
     * 가이드 디자인과 본문 일괄 저장
     * @param documentId 가이드 식별자
     * @param req 기준 수정 시각과 변경 사항
     * @return 저장한 수정 시각
     * @throws ApiException 대상이 없거나 수정 시각 또는 내용이 유효하지 않은 경우
     */
    @Override
    @PatchMapping("/api/documents/{documentId}/design")
    public ResponseVo updateDesign(@PathVariable long documentId, @Valid @RequestBody GuidDesignRequest req) {
        List<GuidBodyVo> bodyList = req.getBodies().stream()
                .map(body -> GuidBodyVo.of(body.getPageNumber(), body.getBlockId(), body.getContent())).toList();
        Instant updatedAt = this.guidService.updateDesign(documentId, req.getExpectedUpdatedAt(),
                GuidDesignVo.of(req.getDesigns()), bodyList);
        return ResponseVo.buildResponse(new GuidBodiesUpdateResponse(updatedAt));
    }

    /**
     * 가이드 상세 조회
     *
     * @param documentId 저장된 가이드 식별자
     * @return 저장된 템플릿 복사본과 작성 설정을 담은 공통 응답
     * @throws ApiException 해당 식별자의 가이드가 없는 경우
     */
    @Override
    @GetMapping("/api/documents/{documentId}")
    public ResponseVo get(@PathVariable("documentId") long documentId) {
        return ResponseVo.buildResponse(GuidDetailsResponse.from(this.guidService.get(documentId)));
    }

    /**
     * 가이드 삭제
     *
     * @param documentId 삭제할 가이드 식별자
     * @return 응답 데이터가 없는 공통 성공 응답
     * @throws ApiException 해당 식별자의 가이드가 없거나 이미 삭제된 경우
     */
    @Override
    @DeleteMapping("/api/documents/{documentId}")
    public ResponseVo delete(@PathVariable("documentId") long documentId) {
        this.guidService.delete(documentId);
        return ResponseVo.buildResponse();
    }

    /**
     * 가이드 수정
     *
     * @param documentId 수정할 가이드 식별자
     * @param req 가이드 유형, 제목과 페이지별 작성 설정
     * @return 응답 데이터가 없는 공통 성공 응답
     * @throws ApiException 가이드 또는 소스가 없거나 작성 설정이 유효하지 않은 경우
     */
    @Override
    @PutMapping(path = "/api/documents/{documentId}", consumes = MediaType.APPLICATION_JSON_VALUE)
    public ResponseVo update(@PathVariable("documentId") long documentId, @Valid @RequestBody GuidUpdateRequest req) {
        try {
            this.guidService.update(documentId, req);
        } catch (OptimisticLockingFailureException updateFailure) {
            throw this.resolveUpdateFailure(documentId, updateFailure);
        }
        return ResponseVo.buildResponse();
    }

    /**
     * 가이드 본문 저장
     *
     * @param documentId 수정할 가이드 식별자
     * @param req 저장할 단일 대상의 위치와 본문
     * @return 응답 데이터가 없는 공통 성공 응답
     * @throws ApiException 가이드가 없거나 위치가 유효하지 않거나 동시 저장이 충돌한 경우
     */
    @Override
    @PutMapping(path = "/api/documents/{documentId}/bodies", consumes = MediaType.APPLICATION_JSON_VALUE)
    public ResponseVo updateBody(
            @PathVariable("documentId") long documentId, @Valid @RequestBody GuidBodyUpdateRequest req) {
        boolean paragraphTarget = req.getParagraphId() != null;
        int targetId = paragraphTarget ? req.getParagraphId() : req.getBlockId();
        TemplateLayoutType targetLayout = paragraphTarget ? TemplateLayoutType.PARAGRAPH : TemplateLayoutType.GRID;
        try {
            this.guidService.updateBody(documentId, GuidBodyVo.of(req.getPageNumber(), targetId, req.getContent()),
                    targetLayout);
        } catch (OptimisticLockingFailureException updateFailure) {
            throw this.resolveBodyUpdateFailure(documentId, updateFailure);
        }
        return ResponseVo.buildResponse();
    }

    /**
     * 가이드 본문 일괄 저장
     *
     * @param documentId 수정할 가이드 식별자
     * @param req 가이드 유형, 예상 수정 시각과 저장할 본문 목록
     * @return 저장된 수정 시각을 담은 공통 성공 응답
     * @throws ApiException 가이드가 없거나 요청 검증 또는 동시 저장에 실패한 경우
     */
    @Override
    @PatchMapping(path = "/api/documents/{documentId}/bodies", consumes = MediaType.APPLICATION_JSON_VALUE)
    public ResponseVo updateBodies(
            @PathVariable("documentId") long documentId, @Valid @RequestBody GuidBodiesUpdateRequest req) {
        try {
            Instant updatedAt = this.guidService.updateBodies(documentId, req);
            return ResponseVo.buildResponse(new GuidBodiesUpdateResponse(updatedAt));
        } catch (OptimisticLockingFailureException updateFailure) {
            throw this.resolveBodyUpdateFailure(documentId, updateFailure);
        }
    }

    /**
     * 본문 수정 경합을 가이드 삭제 또는 저장 충돌 오류로 변환한다.
     *
     * @param documentId 수정할 가이드 식별자
     * @param updateFailure 저장 시 발생한 잠금 예외
     * @return 삭제가 먼저 확정되면 404 오류, 가이드가 남아 있으면 409 오류
     */
    private RuntimeException resolveBodyUpdateFailure(long documentId, OptimisticLockingFailureException updateFailure) {
        RuntimeException resolvedFailure = this.resolveUpdateFailure(documentId, updateFailure);
        return resolvedFailure == updateFailure
                ? new ApiException(ErrorCode.GUID_BODY_CONFLICT, updateFailure)
                : resolvedFailure;
    }

    /**
     * 수정 트랜잭션이 종료된 뒤 삭제된 가이드에 한해 대상 없음 오류를 반환한다.
     *
     * @param documentId 수정할 가이드 식별자
     * @param updateFailure 저장 시 발생한 잠금 예외
     * @return 대상 없음 오류 또는 원래 잠금 예외
     */
    private RuntimeException resolveUpdateFailure(long documentId, OptimisticLockingFailureException updateFailure) {
        try {
            this.guidService.get(documentId);
        } catch (RuntimeException lookupFailure) {
            if (lookupFailure instanceof ApiException apiException && apiException.getCode() == ErrorCode.GUID_NOT_FOUND) {
                return new ApiException(ErrorCode.GUID_NOT_FOUND, updateFailure);
            }
            updateFailure.addSuppressed(lookupFailure);
        }
        return updateFailure;
    }

    /**
     * 가이드 목록 조회
     *
     * @param pageNumber 1부터 시작하는 페이지 번호
     * @param pageSize 페이지당 항목 수
     * @return 최근 등록순의 가이드 목록 페이지를 담은 공통 응답
     * @throws ApiException 페이지 번호 또는 크기가 유효하지 않은 경우
     */
    @Override
    @GetMapping("/api/documents")
    public ResponseVo list(@RequestParam(name = "page_number", defaultValue = "1") int pageNumber,
                           @RequestParam(name = "page_size", defaultValue = "20") int pageSize) {
        return ResponseVo.buildResponse(PageResponse.from(
                this.guidService.list(pageNumber, pageSize).map(GuidListResponse::from)));
    }

    /**
     * 가이드 등록
     *
     * @param req 가이드 유형, 선택한 템플릿과 페이지별 작성 설정
     * @return 등록한 가이드 식별자를 담은 공통 응답
     * @throws ApiException 템플릿이나 소스가 없거나 작성 설정이 유효하지 않은 경우
     */
    @Override
    @ResponseStatus(HttpStatus.CREATED)
    @PostMapping(path = "/api/documents", consumes = MediaType.APPLICATION_JSON_VALUE)
    public ResponseVo create(@Valid @RequestBody GuidCreateRequest req) {
        long guidId = this.guidService.create(req);
        return ResponseVo.buildResponse(new GuidCreateResponse(guidId));
    }
}
