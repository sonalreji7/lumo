#!/usr/bin/env python3
"""
Clean, deduplicate, filter, and package scraped college faculty data into:
  - lumo_faculty_import.zip (containing faculty.json and images/*)
  - review_faculty.csv
  - skipped_faculty.csv
Uses Python standard library only.
"""

from __future__ import annotations

import csv
import hashlib
import json
import os
import re
import shutil
import subprocess
import tempfile
import zipfile
from collections import Counter
from pathlib import Path
from typing import Any

PROJECT_ROOT = Path(__file__).resolve().parent.parent
FACULTIES_DIR = PROJECT_ROOT / "Faculties"
INPUT_JSON = FACULTIES_DIR / "faculty.json"
INPUT_CSV = FACULTIES_DIR / "faculty.csv"

OUTPUT_ZIP = PROJECT_ROOT / "lumo_faculty_import.zip"
OUTPUT_REVIEW_CSV = PROJECT_ROOT / "review_faculty.csv"
OUTPUT_SKIPPED_CSV = PROJECT_ROOT / "skipped_faculty.csv"

MIN_IMAGE_BYTES = 2048  # 2 KB

# Stacked prefixes/titles (case-insensitive, with or without trailing dot)
PREFIX_PATTERN = re.compile(
    r"^(rev|fr|dr|prof|sr|mr|mrs|ms|miss|smt|sri|adv|capt|lt|er)(?:\.\s*|\s+)",
    re.IGNORECASE,
)

SIR_PREFIXES = {"mr", "fr", "sri"}
MAAM_PREFIXES = {"ms", "mrs", "miss", "sr", "smt"}

# Common trailing degrees/qualifications that may appear without a comma
DEGREE_TOKENS = {
    "phd", "ph.d", "msc", "m.sc", "ma", "m.a", "mcom", "m.com", "mba", "mca",
    "mtech", "m.tech", "btech", "b.tech", "bsc", "b.sc", "ba", "b.a", "bcom",
    "b.com", "mphil", "m.phil", "mlisc", "m.lisc", "blisc", "b.lisc", "bed",
    "b.ed", "med", "m.ed", "net", "set", "jrf", "csir", "ugc", "gate", "icwa",
    "ca", "cs", "llm", "ll.m", "llb", "ll.b", "retd", "guest", "adhoc",
}

NON_PERSON_EXACT = {
    "office", "department", "dept", "vacancy", "vacant", "library",
    "laboratory", "lab", "staff", "staff room", "staffroom", "admin",
    "administration", "management", "college", "hostel", "canteen",
    "chapel", "auditorium", "placement cell", "iqac", "nss", "ncc",
    "committee", "council", "team", "faculty", "non-teaching",
    "non teaching", "support staff", "security", "helpdesk", "help desk",
    "contact", "tba", "tbd", "na", "n/a", "none", "nil", "unknown",
    "test", "placeholder", "coming soon", "to be appointed",
    "guest faculty", "visiting faculty", "library team", "office staff",
    "teaching staff", "non-teaching staff", "non teaching staff",
}

NON_PERSON_KEYWORDS = {
    "vacancy", "vacant", "office", "department", "library", "laboratory",
    "staff room", "staffroom", "helpdesk", "help desk", "auditorium",
    "hostel", "canteen", "chapel", "committee", "placement cell",
    "coming soon", "to be appointed", "placeholder",
}


def detect_image_format(data: bytes) -> str | None:
    """Detect actual image format from file magic bytes."""
    if len(data) < 12:
        return None
    if data[:3] == b"\xff\xd8\xff":
        return "jpg"
    if data[:8] == b"\x89PNG\r\n\x1a\n":
        return "png"
    if data[:4] == b"RIFF" and data[8:12] == b"WEBP":
        return "webp"
    if data[:6] in (b"GIF87a", b"GIF89a"):
        return "gif"
    head_text = data[:256].lstrip().lower()
    if head_text.startswith((b"<svg", b"<?xml", b"<!doctype", b"<html")):
        return "svg_or_html"
    return None


def convert_to_jpg_if_supported(src_path: Path, fmt: str, tmp_dir: Path) -> tuple[bytes, str] | None:
    """Try converting WebP/GIF to JPG using macOS sips if available."""
    if fmt not in ("webp", "gif"):
        return None
    sips_bin = shutil.which("sips")
    if not sips_bin:
        return None
    out_path = tmp_dir / f"{src_path.stem}_{hashlib.md5(str(src_path).encode()).hexdigest()[:8]}.jpg"
    try:
        res = subprocess.run(
            [sips_bin, "-s", "format", "jpeg", str(src_path), "--out", str(out_path)],
            capture_output=True,
            timeout=15,
            check=False,
        )
        if res.returncode == 0 and out_path.exists():
            converted = out_path.read_bytes()
            if len(converted) >= MIN_IMAGE_BYTES and detect_image_format(converted) == "jpg":
                return converted, "jpg"
    except Exception:
        return None
    return None


def strip_prefixes_and_infer_honorific(raw_name: str) -> tuple[str, list[str], str]:
    """
    Strip stacked prefixes and infer honorific ('Sir', 'Ma\'am', or 'AUTO').
    Returns (remainder_without_prefixes, stripped_prefixes, honorific).
    """
    text = re.sub(r"\s+", " ", raw_name).strip()
    stripped: list[str] = []
    while True:
        match = PREFIX_PATTERN.match(text)
        if not match:
            break
        prefix = match.group(1).lower()
        stripped.append(prefix)
        text = text[match.end():].lstrip()

    honorific = "AUTO"
    for p in stripped:
        if p in SIR_PREFIXES:
            honorific = "Sir"
            break
        if p in MAAM_PREFIXES:
            honorific = "Ma'am"
            break

    return text, stripped, honorific


def strip_trailing_notes(name_no_prefix: str) -> str:
    """Strip trailing qualifications/notes after ',' or '('."""
    cleaned = re.split(r"[,(]", name_no_prefix, maxsplit=1)[0].strip()
    return cleaned


def is_non_person(name_clean: str) -> bool:
    """Check if the cleaned name is blank or represents a non-person entity."""
    if not name_clean:
        return True
    lower = re.sub(r"[^a-z0-9\s-]", " ", name_clean.lower())
    lower = re.sub(r"\s+", " ", lower).strip()
    if not lower or not any(ch.isalpha() for ch in lower):
        return True
    if lower in NON_PERSON_EXACT:
        return True
    tokens = set(lower.split())
    if tokens & {"vacancy", "vacant", "department", "office", "library", "laboratory", "staffroom", "placeholder"}:
        return True
    for kw in NON_PERSON_KEYWORDS:
        if kw in lower and len(lower.split()) <= 4:
            return True
    return False


def extract_first_name(name_clean: str) -> str:
    """
    Extract first real name token, skipping leading single-letter initials.
    Title-cases cleanly.
    """
    # Split on whitespace and dots so 'K.V. Mathew' -> ['K', 'V', 'Mathew']
    raw_tokens = re.split(r"[\s.]+", name_clean)
    for tok in raw_tokens:
        # Remove edge punctuation while keeping internal hyphens/apostrophes
        tok = re.sub(r"^[^A-Za-z]+|[^A-Za-z'-]+$", "", tok)
        if not tok:
            continue
        alpha_only = re.sub(r"[^A-Za-z]", "", tok)
        if not alpha_only:
            continue
        if alpha_only.lower() in DEGREE_TOKENS:
            continue
        # Skip single-letter initials
        if len(alpha_only) == 1:
            continue
        # Clean title-casing preserving hyphenated parts like Ann-Mary
        parts = [p[0].upper() + p[1:].lower() if p else "" for p in tok.split("-")]
        return "-".join(parts)
    return ""


def normalize_name_for_dedup(raw_name: str) -> str:
    """
    Normalize name for deduplication:
    lowercase, strip prefixes, degrees, trailing notes, punctuation, and spaces.
    """
    no_prefix, _, _ = strip_prefixes_and_infer_honorific(raw_name)
    no_notes = strip_trailing_notes(no_prefix)
    # Remove degree tokens if any remain
    tokens = re.split(r"[\s.,]+", no_notes.lower())
    filtered = [t for t in tokens if t and t not in DEGREE_TOKENS]
    joined = "".join(filtered)
    return re.sub(r"[^a-z0-9]", "", joined)


def role_priority(role: str) -> int:
    """Higher score = higher priority role."""
    r = role.strip().lower()
    if not r:
        return 0
    if "vice principal" in r or "vice-principal" in r:
        return 90
    if "principal" in r:
        return 100
    if any(k in r for k in ("dean", "director", "registrar", "bursar", "controller", "manager")):
        return 80
    if "hod" in r or "head of" in r or re.search(r"\bhead\b", r):
        return 70
    if "associate professor" in r or "assoc. prof" in r:
        return 50
    if "assistant professor" in r or "asst. prof" in r:
        return 40
    if "professor" in r:
        return 60
    if any(k in r for k in ("lecturer", "faculty", "teacher", "instructor", "tutor")):
        return 30
    return 20


def clean_text(val: Any) -> str:
    if val is None:
        return ""
    if isinstance(val, list):
        val = "; ".join(str(x).strip() for x in val if str(x).strip())
    return re.sub(r"\s+", " ", str(val)).strip()


def load_source_records() -> list[dict[str, str]]:
    """
    Load records from Faculties/faculty.json (and enrich missing role from faculty.csv if present).
    """
    csv_roles_by_key: dict[tuple[str, str], str] = {}
    csv_rows: list[dict[str, str]] = []
    if INPUT_CSV.exists():
        with INPUT_CSV.open("r", encoding="utf-8-sig", newline="") as f:
            reader = csv.DictReader(f)
            for row in reader:
                norm_row = {k: clean_text(v) for k, v in row.items()}
                csv_rows.append(norm_row)
                csv_roles_by_key[(norm_row.get("name", ""), norm_row.get("photo_file", ""))] = norm_row.get("role", "")

    if INPUT_JSON.exists():
        with INPUT_JSON.open("r", encoding="utf-8") as f:
            data = json.load(f)
        records: list[dict[str, str]] = []
        for item in data:
            name = clean_text(item.get("name", ""))
            photo_file = clean_text(item.get("photo_file", ""))
            role = clean_text(item.get("role", ""))
            if not role:
                role = csv_roles_by_key.get((name, photo_file), "")
            department = clean_text(item.get("group", "") or item.get("department", ""))
            details = clean_text(item.get("details", ""))
            records.append({
                "name": name,
                "role": role,
                "department": department,
                "photo_file": photo_file,
                "details": details,
            })
        return records

    if csv_rows:
        return [
            {
                "name": r.get("name", ""),
                "role": r.get("role", ""),
                "department": r.get("group", "") or r.get("department", ""),
                "photo_file": r.get("photo_file", ""),
                "details": r.get("details", ""),
            }
            for r in csv_rows
        ]

    raise FileNotFoundError(f"Neither {INPUT_JSON} nor {INPUT_CSV} was found.")


def choose_better_department(dept_a: str, dept_b: str, prefer_a: bool) -> str:
    """Prefer specific academic department over generic groups when merging."""
    generic = {"administration", "management", "college council", "council", "administrative staff", ""}
    a_gen = dept_a.strip().lower() in generic
    b_gen = dept_b.strip().lower() in generic
    if a_gen and not b_gen:
        return dept_b
    if b_gen and not a_gen:
        return dept_a
    return dept_a if (prefer_a and dept_a) or not dept_b else dept_b


def main() -> None:
    records = load_source_records()
    skipped_rows: list[dict[str, str]] = []
    skip_reasons: Counter[str] = Counter()

    kept_entries: list[dict[str, Any]] = []
    by_norm_name: dict[str, int] = {}
    by_md5: dict[str, int] = {}

    with tempfile.TemporaryDirectory() as tmp_dir_str:
        tmp_dir = Path(tmp_dir_str)

        for row in records:
            raw_name = row["name"]
            role = row["role"]
            department = row["department"]
            photo_rel = row["photo_file"]

            def log_skip(reason: str, detail: str = "") -> None:
                skip_reasons[reason] += 1
                skipped_rows.append({
                    "rawName": raw_name,
                    "role": role,
                    "department": department,
                    "photo_file": photo_rel,
                    "reason": reason,
                    "details": detail,
                })

            if not raw_name:
                log_skip("blank_name")
                continue

            name_no_prefix, _, honorific = strip_prefixes_and_infer_honorific(raw_name)
            name_clean = strip_trailing_notes(name_no_prefix)

            if is_non_person(name_clean):
                log_skip("non_person_label", f"cleaned='{name_clean}'")
                continue

            first_name = extract_first_name(name_clean)
            if not first_name:
                log_skip("no_extractable_first_name", f"cleaned='{name_clean}'")
                continue

            if not photo_rel:
                log_skip("missing_photo_path")
                continue

            img_path = FACULTIES_DIR / photo_rel
            if not img_path.is_file():
                log_skip("missing_image_file", str(photo_rel))
                continue

            try:
                img_bytes = img_path.read_bytes()
            except OSError as exc:
                log_skip("unreadable_image_file", str(exc))
                continue

            if len(img_bytes) < MIN_IMAGE_BYTES:
                log_skip("tiny_placeholder_image", f"{len(img_bytes)} bytes")
                continue

            fmt = detect_image_format(img_bytes)
            if fmt in ("webp", "gif"):
                converted = convert_to_jpg_if_supported(img_path, fmt, tmp_dir)
                if converted is not None:
                    img_bytes, fmt = converted
                else:
                    log_skip("unsupported_image_format", fmt)
                    continue
            elif fmt not in ("jpg", "png"):
                log_skip("unsupported_image_format", fmt or "unknown_bytes")
                continue

            img_md5 = hashlib.md5(img_bytes).hexdigest()
            norm_name = normalize_name_for_dedup(raw_name)
            if not norm_name:
                log_skip("empty_normalized_name")
                continue

            # Check duplicates by normalized name or image MD5
            existing_idx = by_norm_name.get(norm_name)
            dup_reason = "duplicate_name"
            if existing_idx is None:
                existing_idx = by_md5.get(img_md5)
                dup_reason = "duplicate_image_md5"

            if existing_idx is not None:
                existing = kept_entries[existing_idx]
                new_prio = role_priority(role)
                old_prio = role_priority(existing["role"])
                prefer_new_role = new_prio > old_prio

                if prefer_new_role:
                    existing["role"] = role
                elif not existing["role"] and role:
                    existing["role"] = role

                existing["department"] = choose_better_department(
                    role and department or department,
                    existing["department"],
                    prefer_new_role,
                )

                # Keep any known gender honorific over AUTO
                if existing["honorific"] == "AUTO" and honorific != "AUTO":
                    existing["honorific"] = honorific

                # Keep richer rawName if existing lacked prefix or was shorter
                if prefer_new_role and len(raw_name) >= len(existing["rawName"]):
                    existing["rawName"] = raw_name
                    existing["firstName"] = first_name

                # Register both keys so subsequent matches converge
                by_norm_name.setdefault(norm_name, existing_idx)
                by_md5.setdefault(img_md5, existing_idx)

                log_skip(
                    dup_reason,
                    f"merged into '{existing['rawName']}' (kept role='{existing['role']}', honorific='{existing['honorific']}')",
                )
                continue

            entry_idx = len(kept_entries)
            kept_entries.append({
                "rawName": raw_name,
                "firstName": first_name,
                "honorific": honorific,
                "role": role,
                "department": department,
                "img_bytes": img_bytes,
                "img_ext": fmt,
                "norm_name": norm_name,
                "img_md5": img_md5,
            })
            by_norm_name[norm_name] = entry_idx
            by_md5[img_md5] = entry_idx

    # Assign sequential IDs and build final JSON + ZIP + CSVs
    final_records: list[dict[str, str]] = []
    with zipfile.ZipFile(OUTPUT_ZIP, "w", compression=zipfile.ZIP_DEFLATED) as zf:
        for i, entry in enumerate(kept_entries, start=1):
            fac_id = f"fac_{i:03d}"
            image_file = f"images/{fac_id}.{entry['img_ext']}"
            zf.writestr(image_file, entry["img_bytes"])
            final_records.append({
                "id": fac_id,
                "rawName": entry["rawName"],
                "firstName": entry["firstName"],
                "honorific": entry["honorific"],
                "role": entry["role"],
                "department": entry["department"],
                "imageFile": image_file,
            })

        zf.writestr("faculty.json", json.dumps(final_records, indent=2, ensure_ascii=False))

    fieldnames = ["id", "rawName", "firstName", "honorific", "role", "department", "imageFile"]
    with OUTPUT_REVIEW_CSV.open("w", encoding="utf-8", newline="") as f:
        writer = csv.DictWriter(f, fieldnames=fieldnames)
        writer.writeheader()
        writer.writerows(final_records)

    skip_fieldnames = ["rawName", "role", "department", "photo_file", "reason", "details"]
    with OUTPUT_SKIPPED_CSV.open("w", encoding="utf-8", newline="") as f:
        writer = csv.DictWriter(f, fieldnames=skip_fieldnames)
        writer.writeheader()
        writer.writerows(skipped_rows)

    honorific_counts = Counter(r["honorific"] for r in final_records)
    print(f"Total source rows: {len(records)}")
    print(f"Kept unique faculty: {len(final_records)}")
    print(f"Skipped/merged rows: {len(skipped_rows)}")
    print(f"Skip reasons breakdown: {dict(skip_reasons)}")
    print(f"Honorific breakdown: {dict(honorific_counts)}")
    print(f"Created: {OUTPUT_ZIP.name} ({OUTPUT_ZIP.stat().st_size / (1024 * 1024):.2f} MB), {OUTPUT_REVIEW_CSV.name}, {OUTPUT_SKIPPED_CSV.name}")
    print("\n5 sample rows from review_faculty.csv:")
    for r in final_records[:5]:
        print(r)


if __name__ == "__main__":
    main()
