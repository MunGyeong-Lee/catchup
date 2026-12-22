export const templateDocumentTypes = {
  RESUME: '이력서',
  PORTFOLIO: '포트폴리오',
  CAREER_DESCRIPTION: '경력기술서',
  COVER_LETTER: '자기소개서',
}

export const gridColumnCount = 12
const maxInteger = 2147483647

export function isParagraphTemplate(documentType) {
  return documentType === 'COVER_LETTER'
}

export function isGridPlacementValid({ row, column, columnSpan, rowSpan = 1 }) {
  return [row, column, columnSpan, rowSpan].every(value => Number.isInteger(value) && value > 0 && value <= maxInteger)
    && column + columnSpan - 1 <= gridColumnCount && row + rowSpan - 1 <= maxInteger
}

export function placementsOverlap(first, second) {
  return first.row < second.row + (second.rowSpan ?? 1) && second.row < first.row + (first.rowSpan ?? 1)
    && first.column < second.column + second.columnSpan && second.column < first.column + first.columnSpan
}

function adjustAxis(start, span, offset, limit, edge) {
  const end = start + span - 1
  if (edge === 'move') return [Math.max(1, Math.min(limit - span + 1, start + offset)), span]
  if (edge === 'start') {
    const nextStart = Math.max(1, Math.min(end, start + offset))
    return [nextStart, end - nextStart + 1]
  }
  if (edge === 'end') return [start, Math.max(1, Math.min(limit - start + 1, span + offset))]
  return [start, span]
}

/** 이동은 크기를 유지하고, 크기 조절은 잡은 변의 반대편을 고정한다. */
export function adjustGridPlacement(placement, handle, rowOffset, columnOffset, rowCount) {
  const vertical = handle.startsWith('n') ? 'start' : handle.startsWith('s') ? 'end' : handle
  const horizontal = handle === 'move' ? 'move' : handle.endsWith('w') ? 'start' : handle.endsWith('e') ? 'end' : null
  const [row, rowSpan] = adjustAxis(placement.row, placement.rowSpan, rowOffset, rowCount, vertical)
  const [column, columnSpan] = adjustAxis(placement.column, placement.columnSpan, columnOffset, gridColumnCount, horizontal)
  return { row, column, rowSpan, columnSpan }
}

export function overlappingBlockIds(blocks) {
  const ids = new Set()
  for (const [index, block] of blocks.entries()) {
    for (let previous = 0; previous < index; previous++) {
      const other = blocks[previous]
      if (placementsOverlap(block.placement, other.placement)) {
        ids.add(block.id)
        ids.add(other.id)
      }
    }
  }
  return ids
}

/** 상세 API 응답을 기존 편집 화면의 페이지와 블록 구조로 변환한다. */
export function restoreTemplateDraft(template) {
  const { document_type: documentType, title, structure } = template
  if (!Object.hasOwn(templateDocumentTypes, documentType) || typeof title !== 'string') {
    throw new Error('Invalid template detail response')
  }

  const paragraphMode = isParagraphTemplate(documentType)
  const pages = structure.pages.map((page, index) => paragraphMode ? {
    id: page.heading_id,
    paragraphs: [...page.paragraph_ids],
  } : {
    id: index + 1,
    orientation: page.orientation,
    ...(page.design && { design: page.design }),
    blocks: page.blocks.map(({ id, type, title, placement }) => ({
      id,
      type,
      title: title ?? '',
      placement: {
        row: placement.row,
        column: placement.column,
        columnSpan: placement.column_span,
        rowSpan: placement.row_span,
      },
    })),
  })
  return { documentType, title, pages, ...(template.writing_settings && { writing: template.writing_settings }) }
}

function gridPagePayload(page, fieldErrors) {
  if (!page.blocks.length) fieldErrors.blocks = '페이지마다 블록을 한 개 이상 추가해 주세요.'
  if (page.blocks.some(block => !isGridPlacementValid(block.placement))) {
    fieldErrors.placement = '블록이 배치 범위를 벗어났습니다.'
  }
  if (!page.design && overlappingBlockIds(page.blocks).size) fieldErrors.blocks = '블록이 겹칩니다.'
  // Keep the old non-overlapping grid as a fallback for readers without design support.
  const synthesizeGrid = page.design && overlappingBlockIds(page.blocks).size > 0
  const blocks = page.blocks.map(({ id, type, title, placement }, index) => {
    const { row, column, columnSpan, rowSpan } = synthesizeGrid
      ? { row: index + 1, column: 1, columnSpan: 12, rowSpan: 1 } : placement
    return { id, type, title, placement: { row, column, column_span: columnSpan, row_span: rowSpan } }
  })
  return { orientation: page.orientation, blocks, ...(page.design && { design: page.design }) }
}

function paragraphPagePayload(page, fieldErrors) {
  if (!page.paragraphs.length) fieldErrors.paragraphIds = '문항마다 문단을 한 개 이상 추가해 주세요.'
  return { heading_id: page.id, paragraph_ids: page.paragraphs.map((_, index) => index + 1) }
}

/** 현재 화면의 배치와 순서를 등록 API의 구조로 변환한다. */
export function buildTemplateRequest(documentType, title, pages) {
  const fieldErrors = {}
  if (!Object.hasOwn(templateDocumentTypes, documentType)) fieldErrors.documentType = '문서 유형을 선택해 주세요.'
  if (!title.trim()) fieldErrors.title = '템플릿 제목을 입력해 주세요.'
  if (!pages.length) fieldErrors.pages = '페이지를 한 개 이상 추가해 주세요.'

  const toPagePayload = isParagraphTemplate(documentType) ? paragraphPagePayload : gridPagePayload
  const structure = { pages: pages.map(page => toPagePayload(page, fieldErrors)) }
  return { payload: { document_type: documentType, title, structure }, fieldErrors }
}
