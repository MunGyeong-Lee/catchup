const maxBytes = 20 * 1024 * 1024
export const uuid = /^[0-9a-f]{8}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{12}$/i

// Only the two forms produced by DocumentWorkspace are eligible for capture.
function assetUrl(assetId, resolveAssetUrl) {
  if (!uuid.test(assetId)) throw new Error('Invalid asset ID')
  const url = resolveAssetUrl?.(assetId)
  const blobPrefix = 'blob:' + location.origin + '/'
  if (typeof url === 'string' && url.startsWith(blobPrefix) && uuid.test(url.slice(blobPrefix.length))) return url
  if (typeof url === 'string' && /^\/api\/documents\/[1-9]\d*\/assets\//.test(url)
    && url.split('/').length === 6 && url.endsWith('/' + assetId)) return location.origin + url
  throw new Error('Invalid asset URL')
}

// Check encoded dimensions before handing compressed bytes to the decoder.
function dimensions(bytes) {
  const data = new DataView(bytes.buffer, bytes.byteOffset, bytes.length)
  if (data.getUint32(0) === 0x89504e47 && data.getUint32(4) === 0x0d0a1a0a) {
    return [data.getUint32(16), data.getUint32(20)]
  }
  if (data.getUint16(0) === 0xffd8) {
    let offset = 2
    while (bytes[offset] === 0xff) {
      while (bytes[offset] === 0xff) offset++
      const marker = bytes[offset++]
      const length = data.getUint16(offset)
      if (length < 2 || marker === 0xda) break
      if ([0xc0, 0xc1, 0xc2].includes(marker)) return [data.getUint16(offset + 5), data.getUint16(offset + 3)]
      offset += length
    }
  }
  throw new Error('Invalid image')
}

export async function drawAsset(context, block, resolveAssetUrl, signal, width, height) {
  const response = await fetch(assetUrl(block.assetId, resolveAssetUrl), {
    mode: 'same-origin', redirect: 'error', signal,
  })
  if (!response.ok || !response.body) throw new Error('Image unavailable')
  const reader = response.body.getReader()
  const chunks = []
  let size = 0
  try {
    while (true) {
      const { done, value } = await reader.read()
      if (done) break
      size += value.length
      if (size > maxBytes) throw new Error('Image too large')
      chunks.push(value)
    }
  } finally {
    await reader.cancel().catch(() => {})
  }
  const image = new Blob(chunks)
  const [sourceWidth, sourceHeight] = dimensions(new Uint8Array(await image.arrayBuffer()))
  if (!sourceWidth || !sourceHeight || sourceWidth * sourceHeight > 16_000_000) throw new Error('Invalid image size')
  signal.throwIfAborted()
  const bitmap = await createImageBitmap(image)
  try {
    signal.throwIfAborted()
    const fit = block.fit === 'cover' ? Math.max : Math.min
    const scale = fit(width / bitmap.width, height / bitmap.height)
    const w = bitmap.width * scale
    const h = bitmap.height * scale
    context.drawImage(bitmap, (width - w) / 2, (height - h) / 2, w, h)
  } finally {
    bitmap.close()
  }
}
