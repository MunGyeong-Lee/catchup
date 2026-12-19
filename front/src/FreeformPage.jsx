import { ImageContent } from './ImageEditor.jsx'
import { RichContent } from './RichContent.jsx'
import { getPageLayout } from './freeformLayout.js'
import './FreeformPage.css'

const sideNames = ['top', 'right', 'bottom', 'left']
const fitModes = { CONTAIN: 'contain', COVER: 'cover', STRETCH: '100% 100%' }

function backgroundStyle(background) {
  if (!background) return {}
  const image = /^data:image\/(png|jpeg);base64,/.test(background.image) ? background.image : null
  return { backgroundColor: background.color, opacity: background.opacity,
    backgroundImage: image ? `url("${image}")` : undefined, backgroundSize: fitModes[background.fit] ?? 'cover' }
}

function blockStyle(block, layout, commonStyle = {}, type) {
  const { x, y, width, height, zIndex, style = {} } = block
  const { padding, shadow, radius, borders } = style
  const side = value => `${value * 100 / layout.width}cqw`
  const body = { fontSize: 11, color: '#000000', ...commonStyle.body, ...style.body }
  const css = {
    color: body.color, fontWeight: body.bold ? 700 : 400, fontSize: side(body.fontSize * 25.4 / 72),
    '--card-bg': commonStyle.cardColor, '--card-accent': commonStyle.accentColor,
    '--card-divider': commonStyle.dividerColor, '--card-radius': side(commonStyle.radius ?? 2),
    '--card-gap': side(commonStyle.gap ?? 3),
    left: `${x / layout.innerWidth * 100}%`, top: `${y / layout.innerHeight * 100}%`,
    width: `${width / layout.innerWidth * 100}%`, height: `${height / layout.innerHeight * 100}%`,
    zIndex, borderRadius: side(radius ?? 0),
    padding: sideNames.map(name => side(padding?.[name] ?? (type === 'TEXT' ? 2 : 0))).join(' '),
  }
  if (shadow) {
    const alpha = Math.round(shadow.opacity * 255).toString(16).padStart(2, '0')
    css.boxShadow = `${side(shadow.x)} ${side(shadow.y)} ${side(shadow.blur)} ${shadow.color}${alpha}`
  }
  for (const name of sideNames) {
    const border = borders?.[name]
    if (border) css['border' + name[0].toUpperCase() + name.slice(1)] =
      `${side(border.width * 25.4 / 72)} ${border.style.toLowerCase()} ${border.color}`
  }
  return css
}

/** Shared template/guide view. Geometry and stacking stay independent of content rendering. */
export function FreeformPage({ page, selectedIds = [], onSelect, onDoubleClick, renderContent,
  showGrid, children, surfaceProps, editingId }) {
  const layout = getPageLayout(page)
  const { margins, width, height } = layout
  const contentPosition = { left: margins.left / width * 100 + '%', top: margins.top / height * 100 + '%',
    width: layout.innerWidth / width * 100 + '%', height: layout.innerHeight / height * 100 + '%' }
  return (
    <div className="freeform-paper" style={{ aspectRatio: `${width}/${height}`, '--paper-width': width }}>
      <span className="freeform-background" style={backgroundStyle(page.design.background)} />
      <div className="freeform-surface" data-grid={showGrid || undefined} style={contentPosition} {...surfaceProps}>
        {page.blocks.map((block, index) => {
          const design = page.design.blocks[block.id]
          const label = block.title || `블록 ${index + 1}`
          return (
            <div key={block.id} data-block-id={block.id} className="freeform-block"
              data-selected={selectedIds.includes(block.id)} data-editing={editingId === block.id || undefined} style={blockStyle(design, layout, page.design.commonStyle, block.type)}
              role={editingId === block.id ? undefined : "button"} tabIndex={editingId === block.id ? -1 : 0} aria-label={label} aria-pressed={selectedIds.includes(block.id)}
              onClick={event => onSelect?.(block.id, event)}
              onDoubleClick={event => onDoubleClick?.(block.id, event)}
              onKeyDown={event => {
                if (event.target !== event.currentTarget) return
                if (event.key === 'Enter' || event.key === ' ') {
                  event.preventDefault()
                  onSelect?.(block.id, event)
                }
              }}>
              <span className="freeform-background" style={backgroundStyle(design.style?.background)} />
              <div className="freeform-content">
                {renderContent?.(block, design) ?? (block.type === 'IMAGE_PLACEHOLDER' && design.photo
                  ? <ImageContent design={design} /> : design.content?.length
                    ? <RichContent content={design.content} commonStyle={page.design.commonStyle} style={design.style} />
                    : <span className="freeform-placeholder">{label}</span>)}
              </div>
            </div>
          )
        })}
        {children}
      </div>
    </div>
  )
}
