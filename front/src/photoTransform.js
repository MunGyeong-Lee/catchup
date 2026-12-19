export const defaultPhoto = {
  fit: 'CONTAIN', alignment: 4, rotation: 0, flipX: false, flipY: false, zoom: 1,
  offsetX: 0, offsetY: 0, opacity: 1, radius: 0, circle: false,
}

export function photoSource(photo, sourceUrl) {
  return photo?.removed ? null : photo?.src || sourceUrl
}

// Keep the photo inside its frame on a short axis, and cover the frame on a long axis.
function position(space, alignment, offset) {
  return Math.max(Math.min(space, 0), Math.min(Math.max(space, 0), space * alignment / 2 + offset))
}

/** Rotation precedes fit. Pan is stored as a fraction of the block, independent of editor zoom. */
export function photoGeometry(settings, imageWidth, imageHeight, width, height) {
  const photo = { ...defaultPhoto, ...settings }
  const swapped = photo.rotation % 180 !== 0
  const rotatedWidth = swapped ? imageHeight : imageWidth
  const rotatedHeight = swapped ? imageWidth : imageHeight
  const side = Math.min(width, height)
  const frameWidth = photo.circle ? side : width
  const frameHeight = photo.circle ? side : height
  const fit = photo.fit === 'COVER' ? Math.max : Math.min
  const scale = fit(frameWidth / rotatedWidth, frameHeight / rotatedHeight)
  const drawWidth = (photo.fit === 'STRETCH' ? frameWidth : rotatedWidth * scale) * photo.zoom
  const drawHeight = (photo.fit === 'STRETCH' ? frameHeight : rotatedHeight * scale) * photo.zoom
  const horizontal = frameWidth - drawWidth
  const vertical = frameHeight - drawHeight
  const column = photo.alignment % 3
  const row = Math.floor(photo.alignment / 3)
  const left = position(horizontal, column, width * photo.offsetX)
  const top = position(vertical, row, height * photo.offsetY)
  return {
    centerX: (width - horizontal) / 2 + left, centerY: (height - vertical) / 2 + top,
    width: swapped ? drawHeight : drawWidth, height: swapped ? drawWidth : drawHeight,
    radius: photo.radius / 100 * Math.min(side, drawWidth, drawHeight),
    move(dx, dy) {
      return {
        offsetX: (position(horizontal, 0, left + dx) - horizontal * column / 2) / width,
        offsetY: (position(vertical, 0, top + dy) - vertical * row / 2) / height,
      }
    },
  }
}
