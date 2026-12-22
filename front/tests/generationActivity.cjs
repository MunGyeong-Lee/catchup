const assert = require('node:assert/strict')

// Only inspect the stored result once the activity row is terminal.
async function awaitAppliedJob(page, jobId, timeout) {
  await page.getByRole('heading', { name: '가이드 목록', exact: true }).waitFor()
  await page.getByRole('button', { name: 'AI 생성 작업', exact: true }).click()
  const row = page.locator(`tr[data-job-id="${jobId}"]`)
  await row.getByText(/^(완료|실패|편집 충돌)$/).waitFor({ timeout })
  const result = await page.request.get('/api/generation-jobs/' + jobId)
  assert.equal(result.status(), 200)
  const job = (await result.json()).response
  assert.equal(job.status, 'SUCCEEDED', JSON.stringify(job.failure))
  assert.equal(job.result.application_status, 'APPLIED')
}

module.exports = { awaitAppliedJob }
