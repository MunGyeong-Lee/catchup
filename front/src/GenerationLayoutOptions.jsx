// Permissions belong to this generation request only.
export default function GenerationLayoutOptions({ value, onChange }) {
  return <div className="document-materials">
    <label className="checkbox">
      <input type="checkbox" checked={!!value.allow_layout_adjustment}
        onChange={event => onChange(event.target.checked ? { allow_layout_adjustment: true } : {})} />
      잘리는 블록의 크기와 위치 조정 허용
    </label>
    <label className="checkbox">
      <input type="checkbox" disabled={!value.allow_layout_adjustment} checked={!!value.allow_page_addition}
        onChange={event => onChange(event.target.checked
          ? { allow_layout_adjustment: true, allow_page_addition: true }
          : { allow_layout_adjustment: true })} />
      빈 공간이 부족하면 새 페이지로 이동 허용
    </label>
    <small>이번 생성에서만 적용해요. 간결화와 서식 조정 후에도 잘리는 블록을 옮기고, 직접 작성한 부분과 잠긴 블록은 유지해요.</small>
  </div>
}
