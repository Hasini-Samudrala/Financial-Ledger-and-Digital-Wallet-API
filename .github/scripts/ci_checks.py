#!/usr/bin/env python3
"""Repository validation checks for CI and local verification.

Checks:
1. YAML syntax (OpenAPI & CI workflow) and Java monetary safety lint (no float/double).
2. Secret & sensitive-artifact scanning across tracked/project files.
3. Agent Skills validation (SKILL.md presence, YAML frontmatter, naming, SB-3 citation).
4. Second Brain note schema validation (PARA structure, YAML frontmatter).
5. Internal Obsidian [[wikilink]] validation and ADR SB-3 citation checks.
"""

from __future__ import annotations

import re
import subprocess
import sys
from pathlib import Path

try:
    import yaml  # type: ignore
except ImportError:
    yaml = None

ROOT = Path(__file__).resolve().parents[2]

ALLOWED_ILLUSTRATIVE_KEYS = {
    "flw_550e8400-e29b-41d4-a716-446655440000.a3f1c2d4e5b6a7f8c9d0e1f2a3b4c5d6e7f8a9b0c1d2e3f4a5b6c7d8e9f0a1b2",
}

SECRET_PATTERNS = [
    ("Private key header", re.compile(r"-----BEGIN [A-Z0-9 ]*PRIVATE KEY-----")),
    ("GitHub classic token", re.compile(r"\bgh[pousr]_[A-Za-z0-9]{20,}\b")),
    ("GitHub fine-grained token", re.compile(r"\bgithub_pat_[A-Za-z0-9_]{20,}\b")),
    ("AWS access key ID", re.compile(r"\bAKIA[0-9A-Z]{16}\b")),
    ("Slack token", re.compile(r"\bxox[baprs]-[A-Za-z0-9-]{10,}\b")),
    (
        "API key literal (flw_<uuid>.<64hex>)",
        re.compile(r"flw_[0-9a-fA-F]{8}-[0-9a-fA-F]{4}-[0-9a-fA-F]{4}-[0-9a-fA-F]{4}-[0-9a-fA-F]{12}\.[0-9a-fA-F]{64}"),
    ),
]


def parse_frontmatter(text: str) -> tuple[dict | None, str | None]:
    lines = text.splitlines()
    if not lines or lines[0].strip() != "---":
        return None, "missing YAML frontmatter starting on line 1 with '---'"
    end_idx = None
    for i in range(1, len(lines)):
        if lines[i].strip() == "---":
            end_idx = i
            break
    if end_idx is None:
        return None, "unclosed YAML frontmatter block"

    fm_text = "\n".join(lines[1:end_idx])
    if yaml is not None:
        try:
            data = yaml.safe_load(fm_text)
        except Exception as exc:
            return None, f"invalid YAML frontmatter: {exc}"
        if not isinstance(data, dict):
            return None, "frontmatter must be a YAML mapping"
        return data, None

    data: dict = {}
    current_key: str | None = None
    for raw_line in lines[1:end_idx]:
        stripped = raw_line.strip()
        if not stripped or stripped.startswith("#"):
            continue
        if raw_line.lstrip().startswith("- ") and current_key is not None:
            val = raw_line.lstrip()[2:].strip().strip('"').strip("'")
            if isinstance(data.get(current_key), list):
                data[current_key].append(val)
            else:
                data[current_key] = [val]
            continue
        if ":" in raw_line:
            k, v = raw_line.split(":", 1)
            k = k.strip()
            v = v.strip()
            current_key = k
            if v:
                data[k] = v.strip('"').strip("'")
            else:
                data[k] = []
    return data, None


def strip_code(markdown: str) -> str:
    text = re.sub(r"```.*?```", "", markdown, flags=re.DOTALL)
    text = re.sub(r"`[^`\n]+`", "", text)
    return text


def check_lint_and_yaml(errors: list[str]) -> None:
    if yaml is not None:
        for rel in (".github/workflows/ci.yml", "docs/openapi.yaml"):
            p = ROOT / rel
            try:
                yaml.safe_load(p.read_text(encoding="utf-8"))
            except Exception as exc:
                errors.append(f"[LINT] Invalid YAML in {rel}: {exc}")

    float_re = re.compile(r"\b(?:float|double|Float|Double)\b")
    for java_file in sorted((ROOT / "src/main/java").rglob("*.java")):
        content = java_file.read_text(encoding="utf-8")
        cleaned = re.sub(r"/\*.*?\*/", "", content, flags=re.DOTALL)
        cleaned = re.sub(r"//.*", "", cleaned)
        cleaned = re.sub(r'"(?:\\.|[^"\\])*"', '""', cleaned)
        for lineno, line in enumerate(cleaned.splitlines(), 1):
            if float_re.search(line):
                rel = java_file.relative_to(ROOT).as_posix()
                errors.append(f"[LINT] Prohibited floating-point type in {rel}:{lineno}: {line.strip()}")


def check_secrets(errors: list[str]) -> None:
    tracked: list[str] = []
    try:
        out = subprocess.check_output(["git", "ls-files"], cwd=ROOT, text=True)
        tracked = [line.strip() for line in out.splitlines() if line.strip()]
    except Exception:
        pass

    forbidden_extensions = (".db", ".db-wal", ".db-shm", ".pem", ".key")
    for rel in tracked:
        name = Path(rel).name
        if name == ".env" or (name.startswith(".env.") and name != ".env.example"):
            errors.append(f"[SECRET] Tracked environment file must not be committed: {rel}")
        if rel.endswith(forbidden_extensions):
            errors.append(f"[SECRET] Tracked database/key artifact must not be committed: {rel}")

    main_props = ROOT / "src/main/resources/application.properties"
    if main_props.exists():
        for lineno, line in enumerate(main_props.read_text(encoding="utf-8").splitlines(), 1):
            s = line.strip()
            if s.startswith("#") or "=" not in s:
                continue
            k, v = [part.strip() for part in s.split("=", 1)]
            if k in ("app.admin-api-key", "app.ledger-hmac-secret") and v and not v.startswith("${"):
                errors.append(f"[SECRET] Hardcoded secret value in src/main/resources/application.properties:{lineno} for {k}")

    scan_roots = ["src", "docs", "brain", "skills", "tests", ".github", "ai-sessions", "README.md", "AGENTS.md", "CHANGELOG.md", "pom.xml", ".env.example"]
    files_to_scan: list[Path] = []
    for item in scan_roots:
        p = ROOT / item
        if p.is_file():
            files_to_scan.append(p)
        elif p.is_dir():
            for child in p.rglob("*"):
                if child.is_file() and ".obsidian" not in child.parts and child.suffix.lower() not in (".pdf", ".png", ".jpg", ".jar"):
                    files_to_scan.append(child)

    conflict_re = re.compile(r"^(<{7} |>{7} )")
    for path in sorted(set(files_to_scan)):
        rel = path.relative_to(ROOT).as_posix()
        try:
            text = path.read_text(encoding="utf-8")
        except UnicodeDecodeError:
            continue
        for lineno, line in enumerate(text.splitlines(), 1):
            if conflict_re.match(line):
                errors.append(f"[LINT] Unresolved merge conflict marker in {rel}:{lineno}")
            for label, pat in SECRET_PATTERNS:
                for m in pat.finditer(line):
                    val = m.group(0)
                    if val in ALLOWED_ILLUSTRATIVE_KEYS:
                        continue
                    errors.append(f"[SECRET] {label} detected in {rel}:{lineno}")


def build_brain_index() -> tuple[set[str], set[str], set[str]]:
    brain_dir = ROOT / "brain"
    stems: set[str] = set()
    rel_paths: set[str] = set()
    resource_stems: set[str] = set()
    for p in brain_dir.rglob("*.md"):
        if ".obsidian" in p.parts:
            continue
        rel = p.relative_to(brain_dir).as_posix()[:-3]
        rel_paths.add(rel)
        stems.add(p.stem)
        if p.parent.name == "resources":
            resource_stems.add(p.stem)
            resource_stems.add(f"resources/{p.stem}")
    return stems, rel_paths, resource_stems


REQUIRED_ROOT_SKILLS = [
    "skills/brain/brain-refine/SKILL.md",
    "skills/brain/brain-query/SKILL.md",
    "skills/local-check/SKILL.md",
    "skills/simulate-transfer/SKILL.md",
]

REQUIRED_SUBMISSION_DOCS = [
    "docs/architecture.md",
    "docs/testing.md",
    "docs/defects.md",
    "docs/traceability.md",
    "tests/README.md",
]


def validate_skill_file(skill_md: Path, resource_targets: set[str], errors: list[str]) -> None:
    name_re = re.compile(r"^[a-z0-9]+(-[a-z0-9]+)*$")
    rel = skill_md.relative_to(ROOT).as_posix()
    if not skill_md.is_file():
        errors.append(f"[SKILL] Missing {rel}")
        return
    text = skill_md.read_text(encoding="utf-8")
    fm, err = parse_frontmatter(text)
    if err:
        errors.append(f"[SKILL] {rel}: {err}")
        return
    name = str(fm.get("name", "")).strip()
    desc = str(fm.get("description", "")).strip()
    dir_name = skill_md.parent.name
    if not name:
        errors.append(f"[SKILL] {rel}: missing non-empty 'name' in frontmatter")
    else:
        if not name_re.match(name) or len(name) > 64:
            errors.append(f"[SKILL] {rel}: invalid Agent Skills name '{name}'")
        if name != dir_name:
            errors.append(f"[SKILL] {rel}: frontmatter name '{name}' does not match directory '{dir_name}'")
    if not desc:
        errors.append(f"[SKILL] {rel}: missing non-empty 'description' in frontmatter")

    links = [m.group(1).split("|")[0].split("#")[0].strip() for m in re.finditer(r"\[\[([^\]]+)\]\]", strip_code(text))]
    if not any(target in resource_targets for target in links):
        errors.append(f"[SKILL] {rel}: must cite at least one distilled note in brain/resources/ (SB-3)")


def check_skills(resource_targets: set[str], errors: list[str]) -> None:
    skills_dir = ROOT / "brain/skills"
    if not skills_dir.is_dir():
        errors.append("[SKILL] Missing brain/skills directory")
    else:
        skill_dirs = sorted(d for d in skills_dir.iterdir() if d.is_dir())
        if not skill_dirs:
            errors.append("[SKILL] No skill directories found under brain/skills")
        else:
            for d in skill_dirs:
                validate_skill_file(d / "SKILL.md", resource_targets, errors)

    for rel_skill in REQUIRED_ROOT_SKILLS:
        validate_skill_file(ROOT / rel_skill, resource_targets, errors)


def check_submission_deliverables(errors: list[str]) -> None:
    for rel in REQUIRED_SUBMISSION_DOCS:
        p = ROOT / rel
        if not p.is_file() or not p.read_text(encoding="utf-8").strip():
            errors.append(f"[SUBMISSION] Missing or empty required deliverable: {rel}")

    arch = ROOT / "docs/architecture.md"
    if arch.is_file():
        arch_text = arch.read_text(encoding="utf-8")
        for diagram_token in ("erDiagram", "classDiagram", "flowchart"):
            if diagram_token not in arch_text:
                errors.append(f"[SUBMISSION] docs/architecture.md missing Mermaid '{diagram_token}' diagram")


def check_brain_schema(errors: list[str]) -> None:
    for required in ("brain/index.md", "brain/log.md", "brain/AGENTS.md"):
        p = ROOT / required
        if not p.is_file() or not p.read_text(encoding="utf-8").strip():
            errors.append(f"[BRAIN] Missing or empty required file: {required}")

    for res_md in sorted((ROOT / "brain/resources").glob("*.md")):
        rel = res_md.relative_to(ROOT).as_posix()
        text = res_md.read_text(encoding="utf-8")
        fm, err = parse_frontmatter(text)
        if err:
            errors.append(f"[BRAIN] {rel}: {err}")
            continue
        for key in ("date", "tags", "source"):
            val = fm.get(key)
            if val is None or (isinstance(val, str) and not val.strip()) or (isinstance(val, list) and not val):
                errors.append(f"[BRAIN] {rel}: missing or empty '{key}' in frontmatter")
        if isinstance(fm.get("tags"), str):
            errors.append(f"[BRAIN] {rel}: 'tags' must be a YAML list")
        if not re.search(r"^# .+", text, flags=re.MULTILINE):
            errors.append(f"[BRAIN] {rel}: missing top-level '# ' heading")

    for proj_md in sorted((ROOT / "brain/projects").glob("*.md")):
        rel = proj_md.relative_to(ROOT).as_posix()
        text = proj_md.read_text(encoding="utf-8")
        if not text.strip():
            errors.append(f"[BRAIN] {rel}: file is empty")
            continue
        if text.startswith("---"):
            _, err = parse_frontmatter(text)
            if err:
                errors.append(f"[BRAIN] {rel}: {err}")
        elif not re.search(r"^# .+", text, flags=re.MULTILINE):
            errors.append(f"[BRAIN] {rel}: must start with YAML frontmatter or a '# ' heading")


def check_wikilinks_and_adrs(stems: set[str], rel_paths: set[str], resource_targets: set[str], errors: list[str]) -> None:
    md_files: list[Path] = []
    for p in (ROOT / "brain").rglob("*.md"):
        if ".obsidian" in p.parts or "archive" in p.parts:
            continue
        md_files.append(p)
    if (ROOT / "skills").is_dir():
        md_files.extend(sorted((ROOT / "skills").rglob("*.md")))
    md_files.extend(sorted((ROOT / "docs/adr").glob("*.md")))
    trace_matrix = ROOT / "docs/traceability-matrix.md"
    if trace_matrix.is_file():
        md_files.append(trace_matrix)

    for p in sorted(set(md_files)):
        rel = p.relative_to(ROOT).as_posix()
        text = strip_code(p.read_text(encoding="utf-8"))
        for m in re.finditer(r"\[\[([^\]]+)\]\]", text):
            raw = m.group(1)
            target = raw.split("|")[0].split("#")[0].strip()
            if not target or (target not in stems and target not in rel_paths):
                errors.append(f"[WIKILINK] Broken wikilink [[{raw}]] in {rel}")

    for adr in sorted((ROOT / "docs/adr").glob("ADR-*.md")):
        rel = adr.relative_to(ROOT).as_posix()
        text = strip_code(adr.read_text(encoding="utf-8"))
        links = [m.group(1).split("|")[0].split("#")[0].strip() for m in re.finditer(r"\[\[([^\]]+)\]\]", text)]
        if not any(target in resource_targets for target in links):
            errors.append(f"[ADR] {rel}: must cite at least one distilled note in brain/resources/ (SB-3, SE-3)")


def main() -> int:
    errors: list[str] = []
    stems, rel_paths, resource_targets = build_brain_index()
    check_lint_and_yaml(errors)
    check_secrets(errors)
    check_skills(resource_targets, errors)
    check_submission_deliverables(errors)
    check_brain_schema(errors)
    check_wikilinks_and_adrs(stems, rel_paths, resource_targets, errors)

    if errors:
        print("CI validation checks FAILED:", file=sys.stderr)
        for err in errors:
            print(f"  - {err}", file=sys.stderr)
        return 1

    print("All CI repository validation checks PASSED (lint, secrets, skills, submission files, brain schema, wikilinks, ADR citations).")
    return 0


if __name__ == "__main__":
    raise SystemExit(main())
