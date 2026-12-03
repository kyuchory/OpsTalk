// PR 제목·본문 검사 (docs/14-code-convention.md 12장)
// GitHub Action(pr-check.yml)과 로컬 테스트에서 같이 씁니다. 오류 메시지 배열을 돌려줍니다.

const TYPES = ['feat', 'fe', 'fix', 'refactor', 'test', 'docs', 'chore']
const SCOPES = ['order', 'stock', 'noti', 'agent', 'proj', 'gw', 'sim', 'common', 'infra']
const REQUIRED_SECTIONS = ['브랜치 / 관련 문서', '왜', '변경 내용', '확인 방법', '상대 작업에 주는 영향', '체크리스트']
const SUMMARY_MAX = 50

function checkTitle(title) {
  const errors = []
  const m = /^([a-z]+)(?:\(([a-z]+)\))?(!)?: (.+)$/.exec(title)
  if (!m) {
    return [`제목 형식이 \`type(scope): 요약\` 이 아닙니다. 예) feat(order): 주문 출고 API 추가`]
  }
  const [, type, scope, , summary] = m
  if (!TYPES.includes(type)) errors.push(`type \`${type}\` 은(는) 쓸 수 없습니다. 가능: ${TYPES.join(', ')}`)
  if (scope && !SCOPES.includes(scope)) errors.push(`scope \`${scope}\` 은(는) 쓸 수 없습니다. 가능: ${SCOPES.join(', ')} (생략 가능)`)
  if ([...summary].length > SUMMARY_MAX) errors.push(`요약이 ${[...summary].length}자입니다. ${SUMMARY_MAX}자 이내로 줄이세요.`)
  if (/[.。]$/.test(summary)) errors.push('요약 끝에 마침표를 찍지 않습니다.')
  if (/(습니다|했음|함)$/.test(summary)) errors.push('요약은 명사형으로 끝냅니다. 예) "~ 추가", "~ 수정", "~ 방지"')
  return errors
}

// "## 제목 (필수)" 아래부터 다음 "## " 전까지의 본문
function sections(body) {
  const map = new Map()
  let current = null
  for (const line of body.replace(/<!--[\s\S]*?-->/g, '').split(/\r?\n/)) {
    const h = /^##\s+(.+?)\s*(\(필수\))?\s*$/.exec(line)
    if (h) {
      current = h[1].trim()
      map.set(current, [])
    } else if (current) {
      map.get(current).push(line)
    }
  }
  return map
}

// 템플릿 그대로인 줄(빈 칸, "- ", "- 브랜치:" 처럼 값 없는 라벨)을 뺀 실제 내용
function meaningful(lines) {
  return lines.filter((l) => {
    const t = l.trim()
    if (t === '' || t === '-') return false
    if (/^-\s*[^:]{1,10}:\s*$/.test(t)) return false
    return true
  })
}

function checkBody(body) {
  const errors = []
  if (!body || !body.trim()) return ['PR 본문이 비어 있습니다. 템플릿을 채워 주세요.']
  const secs = sections(body)

  for (const name of REQUIRED_SECTIONS) {
    if (!secs.has(name)) {
      errors.push(`필수 칸 \`## ${name}\` 이(가) 없습니다. 템플릿 제목을 지우지 마세요.`)
      continue
    }
    if (meaningful(secs.get(name)).length === 0) {
      errors.push(`필수 칸 \`## ${name}\` 이(가) 비어 있습니다.${name === '상대 작업에 주는 영향' ? ' 영향이 없으면 "없음"이라고 적으세요.' : ''}`)
    }
  }

  const branch = (secs.get('브랜치 / 관련 문서') || []).find((l) => /^\s*-\s*브랜치:/.test(l))
  if (secs.has('브랜치 / 관련 문서') && !(branch && /브랜치:\s*\S/.test(branch))) {
    errors.push('`- 브랜치:` 에 브랜치 이름을 적어 주세요.')
  }

  const unchecked = (secs.get('체크리스트') || []).filter((l) => /^\s*-\s*\[ \]/.test(l) && !/N\/A/i.test(l))
  if (unchecked.length) {
    errors.push(`체크리스트에 확인하지 않은 항목이 ${unchecked.length}개 있습니다. 해당 없으면 줄 끝에 N/A 를 적으세요.`)
  }
  return errors
}

function checkPr({ title, body, headRef }) {
  const errors = checkTitle(title || '')
  // release 브랜치(main 반영용)는 본문 검사 생략
  if (!(headRef || '').startsWith('release/')) errors.push(...checkBody(body || ''))
  return errors
}

module.exports = { checkPr, checkTitle, checkBody }
