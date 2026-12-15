package com.moon.catchup.service.export;

import com.moon.catchup.common.http.ApiException;
import com.moon.catchup.domain.export.DocumentExportFormat;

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
}
