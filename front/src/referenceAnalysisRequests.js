import { apiFetch } from './apiFetch.js'

export const fields = { layout: '레이아웃', style: '문체 및 어투', sequence: '정보 순서', size: '크기', color: '색상' }
export const messages = {
  IDLE: '아직 분석하지 않았어요.',
  RUNNING: '분석 중이에요. 기다리는 동안 직접 편집할 수 있어요.',
  READY: '분석을 완료했어요.',
  DISCONNECTED: 'ChatGPT 연결을 확인한 뒤 다시 시도해 주세요. 직접 편집도 가능해요.',
  LIMIT: 'ChatGPT 사용 한도에 도달했어요. 직접 편집하거나 나중에 다시 시도해 주세요.',
  FAILED: '분석하지 못했어요. 원본을 확인하고 다시 시도하거나 직접 편집해 주세요.',
}

export async function requestAnalysis(path, options) {
  const response = await apiFetch(path, { cache: 'no-store', ...options })
  if (!response.ok) throw new Error('Analysis request failed')
  const { error, response: analysis } = await response.json()
  if (error !== null || !Object.hasOwn(messages, analysis?.status)) throw new Error('Invalid analysis')
  for (const values of [analysis.current, analysis.candidate]) {
    if (values != null && Object.keys(fields).some(key => typeof values[key] !== 'string')) {
      throw new Error('Invalid analysis fields')
    }
  }
  if (analysis.candidate && (!analysis.edited || !analysis.job || analysis.status !== 'READY')) {
    throw new Error('Invalid analysis candidate')
  }
  return analysis
}
