// #261 supplies the unmodified Google Fonts files in back/src/main/resources/fonts.
// Source revision https://github.com/google/fonts/tree/d50d12f162efc7bde4ce60f64b03949c56c9f317/ofl
// SHA-256 (see each SOURCE.txt and OFL.txt for provenance and license):
// nanummyeongjo/NanumMyeongjo-Regular.ttf 2.032 7ed9e8653a8ed04285d51dc343ffea6eb3d9c73afc27383ea8929ee4ffd03205
// nanumgothiccoding/NanumGothicCoding-Regular.ttf 2.000 a3939976d382ec93c640c834380e56432523b38cce42e0f49514031f0236f026
// Existing NotoSansKR-Regular.ttf 2.004 (09649c0) 013d4c4add3547432edd819ceee5bfee45e3678a739e8edf9f9c78d8e1cd446b

// Keep the serialized family names independent of the CSS aliases. No local()
// source may override the static 400 faces shared with the PDF renderer.
const sans = 'Catchup Noto Sans KR'
const serif = 'Catchup Nanum Myeongjo'
const mono = 'Catchup Nanum Gothic Coding'

export function documentFontFamily(fontFamily) {
  if (fontFamily === 'serif') return `"${serif}", "${sans}"`
  if (fontFamily === 'monospace') return `"${mono}", "${sans}"`
  return `"${sans}"`
}

export async function loadDocumentFonts(fonts) {
  await Promise.all([sans, serif, mono].map(async family => {
    const faces = await fonts.load(`normal 400 11pt "${family}"`, '한글 ABC 123')
    if (!faces.length || faces.some(face => face.status !== 'loaded')) {
      throw new Error(`Document font unavailable: ${family}`)
    }
  }))
  await fonts.ready
}
