package com.moon.catchup.service.guid;

import java.time.Instant;
import java.util.List;
import java.util.UUID;

import com.moon.catchup.common.http.ApiException;
import com.moon.catchup.controller.guid.dto.DocumentDraftRequest;
import com.moon.catchup.controller.guid.dto.GuidBodiesUpdateRequest;
import com.moon.catchup.controller.guid.dto.GuidCreateRequest;
import com.moon.catchup.controller.guid.dto.GuidUpdateRequest;
import com.moon.catchup.domain.guid.GuidBodyVo;
import com.moon.catchup.domain.guid.GuidDesignVo;
import com.moon.catchup.domain.guid.GuidSummaryVo;
import com.moon.catchup.domain.guid.GuidType;
import com.moon.catchup.domain.guid.GuidVo;
import com.moon.catchup.domain.template.ReferenceTemplateVo;
import com.moon.catchup.domain.template.TemplateLayoutType;
import org.springframework.dao.OptimisticLockingFailureException;
import org.springframework.data.domain.Page;

/** 가이드 등록, 조회, 수정과 삭제를 제공한다. */
public interface GuidService {
    /**
     * 검증한 구조를 공용 템플릿 없이 최초 버전과 함께 저장한다.
     * <p>자동 작성은 소재를 생략한 위치에만 {@link DocumentMaterials}의 후보를 연결한다.
     * 그리드형 AI 초안은 {@link DraftLayout}에서 빈 위치를 만들고 사용자가 허용한 프로젝트만 분리한다.
     * @param req 공통 작성 조건
     * @param headingList 순서대로 검증한 항목명
     * @param preferenceRevision 설계 시 사용한 설정 버전. 변경되면 저장을 거절한다.
     * @param proposal 검증한 레퍼런스 배치 또는 일반 초안이면 null
     * @param matchIdList 공고 일치도 순 후보 ID. 자동 매칭을 요청하지 않았으면 null
     * @return 새 문서 식별자
     * @throws ApiException 구조 또는 소재 검증 실패
     */
    public long createDraft(DocumentDraftRequest req, List<String> headingList, List<Long> matchIdList,
                            ReferenceTemplateVo proposal, UUID preferenceRevision);

    /**
     * 문서별 디자인과 변경 본문을 동일한 버전으로 저장한다.
     * @param guidId 가이드 식별자
     * @param expectedUpdatedAt 수정 기준 시각
     * @param design 페이지별 디자인
     * @param bodyList 함께 저장할 그리드 본문
     * @return 저장한 수정 시각
     * @throws ApiException 가이드 누락·버전 충돌·유형 또는 본문 대상 오류
     */
    public Instant updateDesign(long guidId, Instant expectedUpdatedAt, GuidDesignVo design, List<GuidBodyVo> bodyList);

    /**
     * 가이드 식별자로 저장된 상세 내용을 조회한다.
     * <p>독립 사본은 삭제되거나 소유권이 사라진 소재와 문체 및 계획 연결을 조회 시 제외한다.
     * 기존 본문과 이력은 변경하지 않는다.
     *
     * <p>읽기 전용 트랜잭션에서 저장된 템플릿 복사본과 작성 설정을
     * 가이드 유형에 맞게 저장 순서대로 복원한다. 기존 소스 객체에서는 식별자만
     * 읽으며 원본 템플릿은 다시 조회하지 않는다. 사본은 소스 소유권과 연결 상태를 별도로 확인한다.
     *
     * @param guidId 조회할 가이드 식별자
     * @return 저장된 가이드 메타데이터와 복원한 콘텐츠
     * @throws ApiException 가이드가 존재하지 않는 경우 (GUID_NOT_FOUND)
     */
    public GuidVo get(long guidId);

    /**
     * 저장된 가이드의 본문을 저장 순서대로 조회한다.
     *
     * @param guidId 조회할 가이드 식별자
     * @return 저장된 본문 목록. 본문을 저장한 적 없는 가이드는 빈 목록
     * @throws ApiException 가이드가 존재하지 않는 경우 (GUID_NOT_FOUND)
     */
    public List<GuidBodyVo> getBodyList(long guidId);

    /**
     * 가이드 요약을 생성 시각 내림차순으로 페이지 조회한다.
     *
     * <p>생성 시각이 같으면 가이드 식별자 내림차순으로 정렬한다.
     * 조회 결과가 없거나 마지막 페이지를 지나면 전체 건수와 빈 항목을 반환한다.
     *
     * @param pageNumber 1부터 시작하는 페이지 번호
     * @param pageSize 페이지당 항목 수 (1~100)
     * @return 가이드 요약 페이지
     * @throws ApiException 페이지 번호 또는 크기가 허용 범위를 벗어난 경우
     */
    public Page<GuidSummaryVo> list(int pageNumber, int pageSize);

    /**
     * 선택한 템플릿과 작성 설정을 작성 중 가이드로 저장한다.
     *
     * <p>템플릿 범위별 설정과 소유한 레퍼런스의 최신 표현 분석을 첫 버전에 복사한다.
     * 문서에 명시한 값은 복사한 설정보다 우선하고, 원본의 후속 변경은 자동 적용하지 않는다.
     *
     * @param req Bean Validation을 통과한 가이드 등록 요청
     * @return 등록한 가이드 식별자
     * @throws ApiException 템플릿 또는 소스가 없거나 유형과 작성 위치가 유효하지 않은 경우
     */
    public long create(GuidCreateRequest req);

    /**
     * 저장된 가이드의 제목과 작성 설정을 수정한다.
     *
     * <p>요청 유형을 저장된 가이드 유형과 비교하고 JSONB 템플릿 복사본의 페이지·블록·문단을
     * 기준으로 작성 위치와 순서를 검증한다. 소재와 문체도 검증한 뒤 제목과 작성 설정을
     * 한 트랜잭션에서 저장하며 기존 템플릿 복사본과 본문을 보존한다. 제목과 작성 설정이 같으면
     * 기존 JSONB와 수정 시각을 유지한다. 선택한 분석만 최신화하고 삭제되거나 유형이 바뀐 연결을 해제한다. 작성 설정 비교에는 기존 소스 객체를 식별자로 복원한 값을 사용한다.
     *
     * @param guidId 수정할 가이드 식별자
     * @param req Bean Validation을 통과한 가이드 수정 요청
     * @throws ApiException 가이드 또는 선택한 소스가 없거나 유형과 작성 위치가 유효하지 않은 경우
     * @throws OptimisticLockingFailureException 조회 후 가이드가 변경되거나 삭제된 경우
     */
    public void update(long guidId, GuidUpdateRequest req);

    /**
     * 저장된 가이드의 한 블록 또는 문단에 본문을 저장한다.
     *
     * <p>1부터 시작하는 페이지 번호와 텍스트 블록 또는 문단 식별자를 저장된 템플릿
     * 복사본에서 확인한다. 빈 문자열과 앞뒤 공백을 그대로 저장하며 같은 본문을
     * 다시 저장하면 수정 시각을 유지한다. 다른 대상의 본문, 템플릿 복사본과 작성 설정을 보존한다.
     * 조회 후 같은 행이 변경되면 낙관적 잠금으로 후행 쓰기를 거부한다.
     *
     * @param guidId 수정할 가이드 식별자
     * @param body 대상 위치와 저장할 본문
     * @throws ApiException 가이드가 없거나 대상 위치 또는 본문이 유효하지 않은 경우
     * @throws OptimisticLockingFailureException 조회 후 가이드가 변경되거나 삭제된 경우
     */
    public void updateBody(long guidId, GuidBodyVo body);

    /**
     * 요청이 지정한 대상 유형을 확인하고 {@link #updateBody(long, GuidBodyVo)}의 규칙으로 본문을 저장한다.
     *
     * @param guidId 수정할 가이드 식별자
     * @param body 대상 위치와 저장할 본문
     * @param targetLayout 블록이면 GRID, 문단이면 PARAGRAPH
     * @throws ApiException 가이드가 없거나 대상 유형, 위치 또는 본문이 유효하지 않은 경우
     * @throws OptimisticLockingFailureException 조회 후 가이드가 변경되거나 삭제된 경우
     */
    public void updateBody(long guidId, GuidBodyVo body, TemplateLayoutType targetLayout);

    /**
     * 같은 가이드에서 여러 블록 또는 문단의 본문을 한 트랜잭션으로 저장한다.
     *
     * <p>가이드 유형과 수정 시각을 확인한 뒤 모든 대상의 위치와 중복을 검증한다.
     * 요청한 본문만 교체하며 빈 문자열과 공백을 유지한다. 값이 같으면 수정 시각을 유지하고,
     * 실제로 변경하면 PostgreSQL에 저장된 정밀도의 수정 시각을 반환한다.
     *
     * @param guidId 수정할 가이드 식별자
     * @param req Bean Validation을 통과한 본문 일괄 저장 요청
     * @return 일괄 저장이 적용된 가이드의 수정 시각
     * @throws ApiException 가이드가 없거나 유형, 대상 또는 요청 수정 시각이 유효하지 않은 경우
     * @throws OptimisticLockingFailureException 쓰기 전에 가이드가 변경되거나 삭제된 경우
     */
    public Instant updateBodies(long guidId, GuidBodiesUpdateRequest req);

    /**
     * 생성 작업의 완료 트랜잭션에서 접수한 가이드와 같은 저장 상태일 때만 선택 본문을 교체한다.
     * 가이드 행을 잠근 뒤 유형과 DB 수정 시각을 비교하며 삭제된 가이드를 다시 만들지 않는다.
     *
     * @param guidId 접수한 가이드 식별자
     * @param guidType 접수 당시 가이드 유형
     * @param expectedUpdatedAt 접수 당시 DB 수정 시각
     * @param bodyList 검증된 전체 생성 본문
     * @return 본문을 반영했으면 true, 삭제되거나 저장 상태가 달라졌으면 false
     * @throws ApiException 본문 위치가 유효하지 않거나 중복된 경우
     */
    public boolean updateGeneratedBodies(long guidId, GuidType guidType, Instant expectedUpdatedAt,
                                         List<GuidBodyVo> bodyList);

    /**
     * 생성 작업의 완료 트랜잭션에서 접수한 가이드와 같은 저장 상태일 때만 선택 본문을 교체한다.
     * 가이드 행을 잠근 뒤 유형과 DB 수정 시각을 비교하며 삭제된 가이드를 다시 만들지 않는다.
     *
     * @param guidId 접수한 가이드 식별자
     * @param guidType 접수 당시 가이드 유형
     * @param expectedUpdatedAt 접수 당시 DB 수정 시각
     * @param bodyList 검증된 전체 생성 본문
     * @param regeneration 재생성 작업 여부
     * @return 본문을 반영했으면 true, 삭제되거나 저장 상태가 달라졌으면 false
     * @throws ApiException 본문 위치가 유효하지 않거나 중복된 경우
     */
    public boolean updateGeneratedBodies(long guidId, GuidType guidType, Instant expectedUpdatedAt,
                                         List<GuidBodyVo> bodyList, boolean regeneration);

    /**
     * 자유 배치 가이드 생성 결과의 디자인과 본문을 동일한 잠금 안에서 교체한다.
     * @param guidId 대상 가이드
     * @param expectedUpdatedAt 접수 시점의 저장 버전
     * @param referenceIdList 접수한 첨부 버전 목록
     * @param design 변경한 가이드 디자인
     * @param bodyList 생성한 각 블록의 최종 본문
     * @return 가이드가 삭제되거나 편집된 경우 false
     * @throws ApiException 배치나 본문 위치가 올바르지 않은 경우
     */
    public boolean updateGeneratedPortfolio(long guidId, Instant expectedUpdatedAt, List<UUID> referenceIdList,
                                            GuidDesignVo design, List<GuidBodyVo> bodyList);

    /**
     * 자유 배치 가이드 생성 결과의 디자인과 본문을 동일한 잠금 안에서 교체한다.
     * @param guidId 대상 가이드
     * @param expectedUpdatedAt 접수 시점의 저장 버전
     * @param referenceIdList 접수한 첨부 버전 목록
     * @param design 변경한 가이드 디자인
     * @param bodyList 생성한 각 블록의 최종 본문
     * @param regeneration 재생성 작업 여부
     * @return 가이드가 삭제되거나 편집된 경우 false
     * @throws ApiException 배치나 본문 위치가 올바르지 않은 경우
     */
    public boolean updateGeneratedPortfolio(long guidId, Instant expectedUpdatedAt, List<UUID> referenceIdList,
                                            GuidDesignVo design, List<GuidBodyVo> bodyList, boolean regeneration);

    /**
     * 식별자로 대상 가이드를 삭제한다.
     *
     * <p>가이드 잠금 후 활성 작업이 없으면 최종 제목을 생성 이력에 보관하고 FK를 비운다. 원본 템플릿, 참조 소스와 첨부파일,
     * 다른 가이드를 보존한다. 버전 이력을 함께 삭제하고 과거 이력을 포함한 가이드 소유 PNG는 삭제 커밋 후 정리한다. 같은 가이드에 대한 동시 삭제는 한 건만 성공한다.
     *
     * @param guidId 삭제할 가이드 식별자
     * @throws ApiException 대상이 없거나 삭제된 경우(GUID_NOT_FOUND), 대기·생성 중인 경우(GUID_GENERATION_ACTIVE)
     */
    public void delete(long guidId);
}
