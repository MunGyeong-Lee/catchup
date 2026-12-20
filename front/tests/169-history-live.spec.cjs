const assert = require('node:assert/strict')
const { randomUUID } = require('node:crypto')
const { readFile, writeFile } = require('node:fs/promises')
const { join } = require('node:path')
const { test } = require('node:test')
const { CATCHUP_PLAYWRIGHT_MODULE, CATCHUP_CHROMIUM, CATCHUP_BROWSER_URL, CATCHUP_EXPORT_ARTIFACTS } = process.env

// Uses the connected plan. Run only on a disposable database and with synthetic inputs.
test('edits, exports and restores the actual two-page AI portfolio from the #168 live test', {
  skip: process.env.CATCHUP_HISTORY_LIVE !== '1', timeout: 600000,
}, async t => {
  const { chromium } = require(CATCHUP_PLAYWRIGHT_MODULE)
  const browser = await chromium.launch({ executablePath: CATCHUP_CHROMIUM })
  const page = await browser.newPage({ baseURL: CATCHUP_BROWSER_URL, viewport: { width: 1440, height: 1000 } })
  const button = name => page.getByRole('button', { name, exact: true })
  const title = '포트폴리오 연동 ' + randomUUID().slice(0, 8)
  page.setDefaultTimeout(8000)
  const seed = JSON.parse(await readFile(join(CATCHUP_EXPORT_ARTIFACTS, 'portfolio.json'), 'utf8'))
  const pages = seed.template_structure.pages
  pages[1].design.blocks[4].style = { body: { color: '#9C2439', fontSize: 15, bold: true } }
  let templatePath
  let path
  async function request(method, url, data) {
    const response = await page.request.fetch(url, { method, data })
    const result = await response.json()
    assert.ok(response.ok(), JSON.stringify(result))
    return result.response
  }
  t.after(async () => {
    try {
      if (path) await request('DELETE', path)
      if (templatePath) await request('DELETE', templatePath)
    } finally {
      await browser.close()
    }
  })
  const template = await request('POST', '/api/templates', { document_type: 'PORTFOLIO', title, structure: { pages } })
  templatePath = '/api/templates/' + template.template_id
  const guide = await request('POST', '/api/documents', {
    template_id: template.template_id, guid_type: 'PORTFOLIO', title,
    pages: pages.map((entry, index) => ({ page_number: index + 1, blocks: entry.blocks.map(({ id }) => ({ block_id: id })) })),
  })
  path = '/api/documents/' + guide.guid_id
  const get = () => request('GET', path)
  const versions = () => request('GET', path + '/versions?page_number=1&page_size=10')
  await request('PATCH', path + '/bodies', {
    expected_updated_at: (await get()).updated_at, guid_type: 'PORTFOLIO', bodies: seed.bodies,
  })
  const original = await get()
  const openGuide = async () => {
    await button('가이드 목록').click()
    await button(title).click()
    await page.getByRole('navigation', { name: '템플릿 미리 보기 페이지' }).getByRole('button', { name: '2 페이지' }).click()
  }
  await page.goto('/')
  await openGuide()
  const editValue = async text => {
    await page.locator('[data-block-id="3"]').dblclick()
    const value = page.getByRole('textbox', { name: '블록 본문 편집' }).locator('[data-card-field=value]').last()
    await value.click()
    await value.evaluate(field => window.getSelection().selectAllChildren(field))
    await page.keyboard.insertText(text)
    await button('편집 완료').click()
  }
  await editValue('225ms')
  const waitExport = () => page.waitForResponse(response => response.url().endsWith(path + '/export'))
  const [preview] = await Promise.all([waitExport(), button('완성본 미리보기').click()])
  assert.equal(preview.status(), 200)
  await writeFile(join(CATCHUP_EXPORT_ARTIFACTS, 'edited-preview.pdf'), await preview.body())
  await button('편집으로 돌아가기').click()
  assert.deepEqual(await get(), original)
  const history = page.getByRole('dialog', { name: '버전 이력' })
  await button('버전 이력').click()
  await history.getByText(/먼저 저장/).waitFor()
  assert.ok(await button('이 버전 복원').isDisabled())
  await history.getByRole('button', { name: '닫기' }).click()
  const [save] = await Promise.all([
    page.waitForResponse(response => response.url().endsWith(path + '/design')),
    button('가이드 저장').click(),
  ])
  assert.equal(save.status(), 200)
  const edited = await get()
  assert.match(edited.bodies.find(item => item.block_id === 3).content, /225ms/)
  for (const format of ['PDF', 'DOCX', 'JPG']) {
    await page.getByLabel('다운로드 형식').selectOption(format)
    const [download, response] = await Promise.all([page.waitForEvent('download'), waitExport(), button('내려받기').click()])
    assert.equal(response.status(), 200)
    await download.saveAs(join(CATCHUP_EXPORT_ARTIFACTS, 'edited.' + (format === 'JPG' ? 'zip' : format.toLowerCase())))
  }
  assert.deepEqual(await get(), edited)
  await page.goto('/')
  await openGuide()
  async function restorePrevious(expected) {
    const before = await versions()
    await button('버전 이력').click()
    await history.locator('aside > button').nth(1).click()
    await history.getByRole('button', { name: '2 페이지', exact: true }).click()
    await history.getByText(expected, { exact: true }).waitFor()
    await page.screenshot({ path: join(CATCHUP_EXPORT_ARTIFACTS, 'history.png') })
    await button('이 버전 복원').click()
    await button('복원 확인').click()
    await history.waitFor({ state: 'hidden' })
    const after = await versions()
    assert.equal(after.items[0].reason, 'RESTORE')
    assert.equal(after.items[0].restored_from, before.items[1].version_id)
    assert.deepEqual(after.items.slice(1), before.items.slice(0, 9))
  }
  await restorePrevious('230ms')
  assert.deepEqual((await get()).template_structure, original.template_structure)
  await restorePrevious('225ms')
  assert.deepEqual((await get()).template_structure, edited.template_structure)
  if (process.env.CATCHUP_REGENERATE_LIVE === '1') {
    const structure = guide => guide.template_structure.pages.map(item => item.design)
    async function regenerate(name, label, instructions) {
      await button('AI 재생성').click()
      const dialog = page.getByRole('dialog', { name: 'AI 재생성' })
      await dialog.getByRole('radio', { name, exact: true }).check()
      if (label) await dialog.getByRole('checkbox', { name: label }).check()
      await dialog.getByLabel('추가 요청사항').fill(instructions)
      const [accepted] = await Promise.all([
        page.waitForResponse(response => response.url().endsWith(path + '/generation-jobs')),
        button('재생성 시작').click(),
      ])
      const result = await accepted.json()
      assert.equal(accepted.status(), 202, JSON.stringify(result))
      const jobId = result.response.job_id
      t.diagnostic(name + ' ' + jobId)
      const final = await page.waitForResponse(async response => {
        if (!response.url().endsWith('/generation-jobs/' + jobId)) return false
        return ['SUCCEEDED', 'FAILED'].includes((await response.json()).response.status)
      }, { timeout: 180000 })
      const job = (await final.json()).response
      assert.equal(job.status, 'SUCCEEDED', JSON.stringify(job.failure))
      assert.equal(job.result.application_status, 'APPLIED')
      const saved = await get()
      assert.equal((await versions()).items[0].reason, 'REGENERATION')
      await page.goto('/')
      await openGuide()
      return saved
    }
    const body = await regenerate('본문만', /나래 병목 해결/, '존댓말로 고쳐서 작성해 주세요. 캐시를 먼저 언급해 주세요.')
    assert.notDeepEqual(body.bodies, edited.bodies)
    const initialDesign = structure(edited)
    const bodyDesign = structure(body)
    assert.deepEqual(bodyDesign[1], initialDesign[1])
    assert.deepEqual(bodyDesign[0].blocks[1], initialDesign[0].blocks[1])
    assert.deepEqual(bodyDesign[0].commonStyle, initialDesign[0].commonStyle)
    assert.equal(bodyDesign[0].blocks[2].content[0].id, initialDesign[0].blocks[2].content[0].id)
    const styled = await regenerate('디자인만', /나래 성과/, '성과 카드를 세로 방향 COLUMN으로 변경해 주세요.')
    assert.deepEqual(styled.bodies, body.bodies)
    assert.deepEqual(structure(styled)[0], bodyDesign[0])
    assert.equal(structure(styled)[1].blocks[3].content[0].direction, 'COLUMN')
    const selected = await regenerate('블록만', /나래 프로젝트 개요/, '문단 하나로 작성하고 중요한 단어를 강조해 주세요.')
    assert.deepEqual(structure(selected)[1], structure(styled)[1])
    assert.deepEqual(structure(selected)[0].blocks[2], structure(styled)[0].blocks[2])
    const full = await regenerate('전체', null, '본문을 모두 존댓말로 통일해 주세요.')
    assert.deepEqual(structure(full)[1].blocks[4], initialDesign[1].blocks[4])
    await restorePrevious('225ms')
    assert.deepEqual((await get()).template_structure, selected.template_structure)
    assert.deepEqual((await get()).bodies, selected.bodies)
  }
  await editValue('224ms')
  await page.locator('[data-block-id="3"]').getByText('224ms', { exact: true }).waitFor()
})
