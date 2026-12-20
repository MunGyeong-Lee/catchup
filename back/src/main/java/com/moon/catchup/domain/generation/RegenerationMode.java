package com.moon.catchup.domain.generation;

/** 재생성으로 변경할 수 있는 문서 범위를 구분한다. */
public enum RegenerationMode {
    /** 선택한 작성 영역의 본문만 바꾼다. */
    BODY,
    /** 선택한 AI 블록의 문구를 유지하고 서식과 컴포넌트 조합을 바꾼다. */
    DESIGN,
    /** 선택 블록의 생성된 영역을 다시 작성한다. */
    BLOCKS,
    /** 공통 설계와 모든 AI 작성 결과를 다시 생성한다. */
    ALL
}
