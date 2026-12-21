#!/usr/bin/env python3
"""패키지 문서(docs/guide/packages/*.md)가 코드와 맞는지 검사합니다.

- 빠진 파일: 코드에는 있는데 문서에 이름이 없는 파일
- 깨진 링크: 문서가 링크한 코드 파일이 없음 (지웠거나 옮김)
- 개수 불일치: 묶음 행 `api/response/` (6) 의 개수가 실제 폴더 파일 수와 다름

문서에서 `Name` 처럼 백틱으로 쓴 이름을 찾습니다. 비슷한 파일을 묶은 행은
`api/response/` (6) 처럼 폴더와 개수를 쓰면 그 폴더(하위 폴더 제외)의 파일을 모두 다룬 것으로 봅니다.

사용: python3 scripts/check-package-docs.py   (저장소 어디서든)
CI 에는 넣지 않았습니다. 파일을 추가·삭제했을 때 직접 돌려 문서를 고칩니다.
"""
import pathlib
import re
import subprocess
import sys

ROOT = pathlib.Path(__file__).resolve().parent.parent
DOCS = ROOT / "docs" / "guide" / "packages"

# 모듈 → (문서, 소스 루트, 패키지 기준 경로)
MODULES = {
    "common": ("common.md", "common/src/main/java", "com/opstalk/common/"),
    "order-service": ("order.md", "order-service/src/main/java", "com/opstalk/order/"),
    "stock-service": ("stock.md", "stock-service/src/main/java", "com/opstalk/stock/"),
    "notification-service": ("notification.md", "notification-service/src/main/java", "com/opstalk/notification/"),
    "readmodel-projector": ("readmodel.md", "readmodel-projector/src/main/java", "com/opstalk/projector/"),
    "agent-service": ("agent.md", "agent-service/src/main/java", "com/opstalk/agent/"),
    "gateway": ("gateway.md", "gateway/src/main/java", "com/opstalk/gateway/"),
    "simulator": ("simulator.md", "simulator/src/main/java", "com/opstalk/simulator/"),
    "frontend": ("frontend.md", "frontend/src", ""),
}
SOURCE = re.compile(r"\.(java|ts|vue)$")


def code_files(src, base):
    out = subprocess.run(["git", "ls-files", src], cwd=ROOT, capture_output=True, text=True, check=True).stdout
    files = {}
    for line in out.splitlines():
        if not SOURCE.search(line):
            continue
        rel = line[len(src) + 1:]
        if base:
            rel = rel.split(base, 1)[-1]
        name = rel.rsplit("/", 1)[-1]
        if name.endswith(".java"):
            name = name[:-5]
        files[rel] = name
    return files


def check(module):
    doc_name, src, base = MODULES[module]
    doc = DOCS / doc_name
    if not doc.exists():
        return None
    text = doc.read_text()
    ticks = set(re.findall(r"`([^`\n]+)`", text))
    # 묶음 행만 폴더로 인정: `api/response/` (6). 절 제목의 `api/` 는 해당 없음
    folders = {f for f, _ in re.findall(r"`([\w/]+/)` \((\d+)\)", text)}
    files = code_files(src, base)

    missing = []
    for rel, name in sorted(files.items()):
        folder = rel.rsplit("/", 1)[0] + "/" if "/" in rel else ""
        stem = rel.rsplit(".", 1)[0] if rel.endswith(".java") else rel
        covered = (name in ticks or rel in ticks or stem in ticks or folder in folders
                   or any("/" in t and (rel.endswith("/" + t) or stem.endswith("/" + t)) for t in ticks))
        if not covered:
            missing.append(rel)

    stale = []
    for target in re.findall(r"\]\((\.\./[^)#]+\.(?:java|ts|vue))\)", text):
        if not (doc.parent / target).resolve().exists():
            stale.append(f"깨진 링크: {target}")
    for folder, count in re.findall(r"`([\w/]+/)` \((\d+)\)", text):
        real = sum(1 for rel in files if rel.startswith(folder) and "/" not in rel[len(folder):])
        if real != int(count):
            stale.append(f"개수 불일치: {folder} 문서 {count}개, 코드 {real}개")
    return missing, stale, len(files)


def main():
    failed = False
    for module in MODULES:
        result = check(module)
        if result is None:
            print(f"- {module}: 문서 없음 (건너뜀)")
            continue
        missing, stale, total = result
        ok = not missing and not stale
        failed |= not ok
        print(f"{'✓' if ok else '✗'} {module}: 파일 {total}개, 빠진 파일 {len(missing)}개")
        for m in missing:
            print(f"    빠짐: {m}")
        for s in stale:
            print(f"    {s}")
    sys.exit(1 if failed else 0)


if __name__ == "__main__":
    main()
