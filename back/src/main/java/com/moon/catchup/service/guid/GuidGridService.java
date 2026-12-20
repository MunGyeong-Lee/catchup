package com.moon.catchup.service.guid;

import java.time.Instant;
import java.util.UUID;

import com.moon.catchup.common.http.ApiException;
import com.moon.catchup.domain.guid.GuidTableVo;

/** 그리드 가이드의 표와 이미지 자리별 저장 및 사본 읽기를 제공한다. */
public interface GuidGridService {

    /**
     * 가이드 표 저장 작업을 처리한다. 가이드를 잠그고 수정 시각과 저장 위치를 검사한다.
     *
     * @param guidId 가이드 식별자
     * @param expectedUpdatedAt 상세 조회 시각
     * @param table 저장할 표
     * @return 저장된 수정 시각
     * @throws ApiException 대상 누락, 검증 실패, 충돌 또는 파일 처리 실패
     */
    public Instant updateTable(long guidId, Instant expectedUpdatedAt, GuidTableVo table);

    /**
     * 가이드 표 삭제 작업을 처리한다. 가이드를 잠그고 수정 시각과 저장 위치를 검사한다.
     *
     * @param guidId 가이드 식별자
     * @param expectedUpdatedAt 상세 조회 시각
     * @param pageNumber 페이지 번호
     * @param blockId 블록 식별자
     * @return 저장된 수정 시각
     * @throws ApiException 대상 누락, 검증 실패, 충돌 또는 파일 처리 실패
     */
    public Instant deleteTable(long guidId, Instant expectedUpdatedAt, int pageNumber, int blockId);

    /**
     * 가이드 이미지 저장 작업을 처리한다. 가이드를 잠그고 수정 시각과 저장 위치를 검사한다. 별도 예약 후 사본 참조와 예약 해제를 함께 확정한다.
     *
     * @param guidId 가이드 식별자
     * @param expectedUpdatedAt 상세 조회 시각
     * @param pageNumber 페이지 번호
     * @param blockId 블록 식별자
     * @param attachmentId 원본 첨부 식별자
     * @param alt 대체 설명
     * @return 저장된 수정 시각
     * @throws ApiException 대상 누락, 검증 실패, 충돌 또는 파일 처리 실패
     */
    public Instant updateImage(long guidId, Instant expectedUpdatedAt, int pageNumber, int blockId, UUID attachmentId, String alt);

    /**
     * 가이드 이미지 삭제 작업을 처리한다. 가이드를 잠그고 수정 시각과 저장 위치를 검사한다.
     *
     * @param guidId 가이드 식별자
     * @param expectedUpdatedAt 상세 조회 시각
     * @param pageNumber 페이지 번호
     * @param blockId 블록 식별자
     * @return 저장된 수정 시각
     * @throws ApiException 대상 누락, 검증 실패, 충돌 또는 파일 처리 실패
     */
    public Instant deleteImage(long guidId, Instant expectedUpdatedAt, int pageNumber, int blockId);

    /**
     * 현재 가이드나 이전 버전이 보유한 이미지 조회 작업을 처리한다. 공유 잠금으로 읽기 완료까지 사본을 보호한다.
     *
     * @param guidId 가이드 식별자
     * @param imageId 사본 식별자
     * @return PNG 바이트
     * @throws ApiException 대상 누락, 검증 실패, 충돌 또는 파일 처리 실패
     */
    public byte[] getImage(long guidId, UUID imageId);
}
