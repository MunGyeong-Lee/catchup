package com.moon.catchup.controller.guid;

import java.util.UUID;

import com.moon.catchup.common.http.ResponseVo;
import com.moon.catchup.controller.guid.dto.GuidBlockTargetRequest;
import com.moon.catchup.controller.guid.dto.GuidImageRequest;
import com.moon.catchup.controller.guid.dto.GuidTableRequest;
import com.moon.catchup.controller.guid.dto.GuidBodiesUpdateResponse;
import com.moon.catchup.domain.guid.GuidTableVo;
import com.moon.catchup.service.guid.GuidGridService;
import jakarta.validation.Valid;
import lombok.RequiredArgsConstructor;
import org.springframework.http.MediaType;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

/** 그리드 가이드의 표와 이미지 저장 요청 및 PNG 조회를 처리한다. */
@RestController
@RequestMapping("/api/documents/{documentId}")
@RequiredArgsConstructor
public class GuidGridController implements GuidGridDocs {
    private final GuidGridService guidGridService;

    /**
     * 가이드 표 저장
     *
     * @param documentId 가이드 식별자
     * @param req 저장 위치와 수정 조건
     * @return 저장된 수정 시각
     */
    @Override
    @PutMapping(path = "/tables", consumes = MediaType.APPLICATION_JSON_VALUE)
    public ResponseVo updateTable(@PathVariable long documentId,
                                   @Valid @RequestBody GuidTableRequest req) {
        GuidTableVo table = GuidTableVo.of(req.getPageNumber(), req.getBlockId(), req.getHeader(), req.getRows());
        return ResponseVo.buildResponse(new GuidBodiesUpdateResponse(this.guidGridService.updateTable(
                documentId, req.getExpectedUpdatedAt(), table)));
    }

    /**
     * 가이드 표 삭제
     *
     * @param documentId 가이드 식별자
     * @param req 저장 위치와 수정 조건
     * @return 저장된 수정 시각
     */
    @Override
    @DeleteMapping(path = "/tables", consumes = MediaType.APPLICATION_JSON_VALUE)
    public ResponseVo deleteTable(@PathVariable long documentId,
                                   @Valid @RequestBody GuidBlockTargetRequest req) {
        return ResponseVo.buildResponse(new GuidBodiesUpdateResponse(this.guidGridService.deleteTable(
                documentId, req.getExpectedUpdatedAt(), req.getPageNumber(), req.getBlockId())));
    }

    /**
     * 가이드 이미지 저장
     *
     * @param documentId 가이드 식별자
     * @param req 저장 위치와 수정 조건
     * @return 저장된 수정 시각
     */
    @Override
    @PutMapping(path = "/images", consumes = MediaType.APPLICATION_JSON_VALUE)
    public ResponseVo updateImage(@PathVariable long documentId,
                                   @Valid @RequestBody GuidImageRequest req) {
        return ResponseVo.buildResponse(new GuidBodiesUpdateResponse(this.guidGridService.updateImage(
                documentId, req.getExpectedUpdatedAt(), req.getPageNumber(), req.getBlockId(), req.getAttachmentId(), req.getAlt())));
    }

    /**
     * 가이드 이미지 삭제
     *
     * @param documentId 가이드 식별자
     * @param req 저장 위치와 수정 조건
     * @return 저장된 수정 시각
     */
    @Override
    @DeleteMapping(path = "/images", consumes = MediaType.APPLICATION_JSON_VALUE)
    public ResponseVo deleteImage(@PathVariable long documentId,
                                   @Valid @RequestBody GuidBlockTargetRequest req) {
        return ResponseVo.buildResponse(new GuidBodiesUpdateResponse(this.guidGridService.deleteImage(
                documentId, req.getExpectedUpdatedAt(), req.getPageNumber(), req.getBlockId())));
    }

    /**
     * 가이드 이미지 조회
     *
     * @param documentId 가이드 식별자
     * @param imageId 사본 식별자
     * @return PNG 바이트
     */
    @Override
    @GetMapping(path = "/images/{imageId}", produces = MediaType.IMAGE_PNG_VALUE)
    public byte[] getImage(@PathVariable long documentId,
                                   @PathVariable UUID imageId) {
        return this.guidGridService.getImage(documentId, imageId);
    }
}
