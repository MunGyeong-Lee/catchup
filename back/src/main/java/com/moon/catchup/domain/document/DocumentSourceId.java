package com.moon.catchup.domain.document;

import java.io.Serializable;

import lombok.AllArgsConstructor;
import lombok.EqualsAndHashCode;
import lombok.Getter;
import lombok.NoArgsConstructor;

/** 문서 안에서 같은 소스의 중복 연결을 막는 복합키다. */
@Getter
@EqualsAndHashCode
@NoArgsConstructor
@AllArgsConstructor
public class DocumentSourceId implements Serializable {
    private Long documentId;
    private Long sourceId;
}
