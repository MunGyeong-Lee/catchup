package com.moon.catchup.domain.guid;

/** 문서가 변경된 시점의 저장 사유를 구분한다. */
public enum GuidVersionReason {
    INITIAL, MANUAL, GENERATION, REGENERATION, RESTORE
}
