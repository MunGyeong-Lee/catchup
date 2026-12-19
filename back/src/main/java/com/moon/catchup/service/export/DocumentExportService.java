package com.moon.catchup.service.export;

import com.moon.catchup.common.http.ApiException;
import com.moon.catchup.domain.export.DocumentExportFormat;
import com.moon.catchup.domain.export.DocumentExportOptionsVo;

/** 저장된 가이드를 요청별 다운로드 파일로 변환한다. */
public interface DocumentExportService {
    /**
     * 같은 저장 버전에서 제목과 본문, 표, 이미지 및 배치를 읽어 변환을 완료한다.
     *
     * @param documentId 저장된 가이드 식별자
     * @param format 검증한 출력 형식
     * @return 전송 후 호출자가 닫아야 하는 결과
     * @throws ApiException 문서 없음, 동시 처리 한도 초과, 시간 초과 또는 변환 실패 시
     */
    public DocumentExportResult createDownload(long documentId, DocumentExportFormat format);
    /**
     * 임시 본문과 페이지 선택을 반영해 미리보기 또는 다운로드를 생성한다.
     * @param documentId 저장된 가이드 식별자
     * @param options 요청 단위 출력 옵션
     * @return 전송 후 닫아야 하는 결과
     * @throws ApiException 대상이 잘못됐거나 다운로드 시 그리드 영역이 초과된 경우
     */
    public DocumentExportResult createExport(long documentId, DocumentExportOptionsVo options);
}
