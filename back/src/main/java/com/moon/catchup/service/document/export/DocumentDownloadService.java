package com.moon.catchup.service.document.export;

import com.moon.catchup.domain.document.DownloadVo;

/** 저장된 소유 문서를 다운로드 파일로 변환한다. */
public interface DocumentDownloadService {
    /**
     * @param documentId 소유 문서 번호
     * @param revision 화면에 표시된 저장 버전
     * @param format PDF 또는 자유배치 PNG
     * @return 전송 후 닫을 파일
     * @throws com.moon.catchup.common.http.ApiException 소유권, 버전, 형식 또는 출력 검증 실패
     */
    public DownloadVo createDownload(long documentId, long revision, String format);
}
