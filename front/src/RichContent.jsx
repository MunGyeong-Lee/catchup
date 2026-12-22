import { pointSize, safeLink } from './richText.js'
import './RichTextEditor.css'

function runStyle(run) {
  return {
    fontSize: run.fontSize != null ? pointSize(run.fontSize) : undefined,
    fontWeight: run.bold == null ? undefined : run.bold ? 700 : 400,
    fontStyle: run.italic ? 'italic' : undefined,
    textDecoration: [run.underline || run.href ? 'underline' : '', run.strike ? 'line-through' : ''].join(' ').trim(),
    backgroundColor: run.highlight, color: run.color ?? (run.href ? 'var(--color-brand)' : undefined),
    letterSpacing: run.letterSpacing != null ? pointSize(run.letterSpacing) : undefined,
  }
}

function Paragraph({ item }) {
  const runs = item.runs?.length && item.runs.map(run => run.text).join('') === item.text
    ? item.runs : [{ text: item.text }]
  return <p data-generated={item.areaId} data-list={item.list ?? 'NONE'} style={{ textAlign: item.align?.toLowerCase(),
    lineHeight: (item.lineHeight ?? 150) / 100, marginLeft: pointSize(item.indent ?? 0),
    paddingTop: pointSize(item.spaceBefore ?? 0), paddingBottom: pointSize(item.spaceAfter ?? 0) }}>
    {runs.map((run, index) => run.href && safeLink(run.href)
      ? <a key={index} style={runStyle(run)} href={run.href} target="_blank" rel="noopener noreferrer">{run.text}</a>
      : <span key={index} style={runStyle(run)}>{run.text}</span>)}
  </p>
}

function Card({ item }) {
  return <div className="rich-card" data-generated={item.areaId} data-variant={item.variant} data-direction={item.direction ?? 'COLUMN'} style={{
    backgroundColor: item.style?.background?.color ?? item.style?.backgroundColor,
    '--card-count': item.items?.length || 1,
  }}>
    {typeof item.title === 'string' && <div data-card-field="title" style={runStyle(item.titleStyle ?? {})}>{item.title}</div>}
    {item.items?.flatMap((field, index) => ['label', 'value'].map(key => typeof field[key] === 'string' &&
      <div key={index + key} data-card-field={key} style={runStyle(field[key + 'Style'] ?? {})}>{field[key]}</div>))}
  </div>
}

export function RichContent({ content, areas }) {
  return <div className="rich-content">
    {content.map(item => {
      if (item.type === 'AREA') {
        const area = areas?.find(value => value.id === item.areaId)
        return <div key={item.id} className="rich-area" data-area-id={item.areaId}
          style={{ ...runStyle(area?.style ?? {}), lineHeight: (area?.style?.lineHeight ?? 150) / 100 }}>{item.name}</div>
      }
      if (item.type === 'TEXT') return <Paragraph key={item.id} item={item} />
      if (item.type === 'DIVIDER') return <hr key={item.id} style={{ borderTopWidth: pointSize(item.width ?? 1),
        borderTopStyle: item.style?.toLowerCase() ?? 'solid', borderTopColor: item.color ?? '#333333' }} />
      return <Card key={item.id} item={item} />
    })}
  </div>
}
