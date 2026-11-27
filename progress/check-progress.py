"""从本机仓库生成可由 file:// 直接读取的检测快照。仅使用 Python 标准库。"""

import argparse
import hashlib
import json
import os
import re
import sys
import tempfile
from datetime import datetime
from pathlib import Path


HERE = Path(__file__).resolve().parent
ROOT = HERE.parent
PLAN = f"{HERE.name}/project-plan.json"
DEVICE = re.compile(r"(CON|PRN|AUX|NUL|CONIN\$|CONOUT\$|(?:COM|LPT)[1-9¹²³])(?:\.|$)", re.I)


class Invalid(ValueError):
    pass


def require(ok, reason):
    if not ok:
        raise Invalid(reason)


def checked_path(relative):
    require(isinstance(relative, str) and relative, "需要仓库相对路径")
    parts = relative.split("/")
    require(all(part not in ("", ".", "..") and not part.endswith((" ", "."))
                and not DEVICE.match(part) for part in parts)
            and not re.search(r'[\\:*?"<>|\x00-\x1f]', relative), f"无效的仓库相对路径 {relative!r}")
    require(parts[0].casefold() != ".git", "禁止读取 Git 内部文件")
    target = ROOT.joinpath(*parts).resolve()
    require(target.is_relative_to(ROOT) and
            not any(part.casefold() == ".git" for part in target.relative_to(ROOT).parts),
            f"路径越出工程或指向 Git 内部文件 {relative}")
    return target


def unique_pairs(pairs):
    obj = {}
    for key, value in pairs:
        require(key not in obj, f"JSON 键重复 {key}")
        obj[key] = value
    return obj


def read_object(raw):
    obj = json.loads(raw.decode("utf-8-sig"), object_pairs_hook=unique_pairs)
    require(isinstance(obj, dict), "JSON 顶层须为对象")
    return obj


def read_bytes(relative):
    path = checked_path(relative)
    require(path.is_file(), f"缺少文件 {relative}")
    return path.read_bytes()


def digest(raw):
    return hashlib.sha256(raw).hexdigest()


def strings(obj, *keys):
    for key in keys:
        require(isinstance(obj.get(key), str) and obj[key].strip(), f"需要非空字段 {key}")


def indexed(rows, key, name):
    require(isinstance(rows, list) and rows, f"{name} 需要非空列表")
    result = {}
    for row in rows:
        require(isinstance(row, dict), f"{name} 条目需要对象")
        strings(row, key)
        value = row[key]
        require(value not in result, f"{name} 重复 {value}")
        result[value] = row
    return result


def validate_plan(plan):
    strings(plan, "project", "approval")
    checked_path(plan["approval"])
    mods = indexed(plan.get("modules"), "id", "模块")
    reqs = indexed(plan.get("requirements"), "id", "需求")
    docs = indexed(plan.get("documents"), "path", "文档")
    choices = indexed(plan.get("decisions"), "id", "裁决")
    for choice in choices.values():
        strings(choice, "title", "scope")
    for doc in docs.values():
        strings(doc, "title")
        checked_path(doc["path"])
    for req in reqs.values():
        strings(req, "title", "acceptance", "module")
        require(req["module"] in mods, f'{req["id"]} 引用未知模块')
    outputs = [checked_path(path) for path in [PLAN, plan["approval"], *docs]]
    for mid, mod in mods.items():
        strings(mod, "title", "phase", "receipt")
        outputs.append(checked_path(mod["receipt"]))
        deps = mod.get("dependsOn")
        require(isinstance(deps, list) and all(isinstance(d, str) and d in mods and d != mid for d in deps),
                f"{mid} 的模块依赖无效")
        require(any(r["module"] == mid for r in reqs.values()), f"{mid} 未映射验收项")
    require(len(set(outputs)) == len(outputs), "计划、文档、回执或裁决路径存在冲突")


def review_time(obj):
    strings(obj, "reviewer", "reviewedAt")
    return record_time(obj["reviewedAt"])


def record_time(value):
    when = datetime.fromisoformat(value.replace("Z", "+00:00"))
    require(when.tzinfo is not None and when <= datetime.now().astimezone(), "记录时间需要时区且不能晚于当前时间")
    return when


def approval_record(raw, mods, decision_ids, baselines, doc_count):
    decision = read_object(raw)
    reviewed = review_time(decision)
    require(len(baselines) == doc_count + 1 and decision.get("baselines") == baselines,
            "裁决与当前计划或设计文档的 SHA-256 不符，请对照基线")
    verdicts = decision.get("decisions")
    require(isinstance(verdicts, dict) and set(verdicts) == set(decision_ids)
            and all(v in ("pending", "approved", "rejected") for v in verdicts.values()), "裁决条目不完整或无效")
    overall = decision.get("decision")
    require(overall in ("pending", "approved", "rejected"), "未知的总体裁决")
    ids = decision.get("scopeModules", [])
    require(isinstance(ids, list) and all(isinstance(i, str) and i in mods for i in ids)
            and len(set(ids)) == len(ids), "放行范围需要明确列举模块 ID，可为空数组")
    require(not ids or overall == "approved", "仅已批准的基线才能列出放行模块")
    return overall, verdicts, ids, reviewed


def snapshot():
    data = dict(project="脉络 2.0", generatedAt=datetime.now().astimezone().isoformat(timespec="seconds"),
                issues=[], modules=[], requirements=[],
                documents=[], decisions=[], gate="待裁决", summary="", approvalPath="", approvalPresent=False,
                approvalValid=False, scope=[])
    try:
        raw = read_bytes(PLAN)
        plan = read_object(raw)
        validate_plan(plan)
        populate(data, plan, raw)
    except (ValueError, OSError, RuntimeError) as exc:
        data.update(gate="检测失败", summary="计划或仓库读取失败，请修复后重新检测。")
        data["issues"].append(str(exc))
    return data


def populate(data, plan, raw_plan):
    data.update(project=plan["project"], approvalPath=plan["approval"])
    baselines = {PLAN: digest(raw_plan)}
    doc_texts = {}
    for doc in plan["documents"]:
        path = doc["path"]
        present = False
        try:
            raw = read_bytes(path)
            doc_text = raw.decode("utf-8-sig")
            require(doc_text.strip(), f"文档为空 {path}")
            baselines[path] = digest(raw)
            doc_texts[path] = doc_text
            present = True
        except (OSError, ValueError) as exc:
            data["issues"].append(str(exc))
        data["documents"].append({**doc, "status": "已起草" if present else "待补文档", "present": present})

    choices = {d["id"]: "待裁决" for d in plan["decisions"]}
    scope = set()
    approval_hash = None
    approved_at = None
    mods = {m["id"] for m in plan["modules"]}
    if checked_path(plan["approval"]).exists():
        data["approvalPresent"] = True
        try:
            raw = read_bytes(plan["approval"])
            overall, verdicts, ids, reviewed = approval_record(raw, mods, choices, baselines, len(plan["documents"]))
            labels = {"approved": "已批准", "pending": "待裁决", "rejected": "已驳回"}
            choices = {k: labels[v] for k, v in verdicts.items()}
            data["gate"] = labels[overall]
            if overall == "approved":
                scope.update(ids)
                approval_hash, approved_at = digest(raw), reviewed
                data.update(approvalValid=True, scope=sorted(scope))
                if not all(v == "approved" for v in verdicts.values()):
                    data["gate"] = "部分放行" if scope else "部分已审"
        except (ValueError, OSError) as exc:
            data["issues"].append(f"架构裁决无效 · {exc}")
            data["gate"] = "裁决待复核"
    data["decisions"] = [{**d, "status": choices[d["id"]]} for d in plan["decisions"]]

    reserved = {checked_path(p) for p in [*baselines, plan["approval"], *(m["receipt"] for m in plan["modules"])]}
    completed = set()
    for mod in plan["modules"]:
        mid = mod["id"]
        aids = sorted({r["acceptance"] for r in plan["requirements"] if r["module"] == mid})
        row = {**mod, "acceptances": aids, "status": "未开始", "detail": "等待明确放行", "evidence": [], "receiptPresent": False}
        if mid in scope:
            row.update(status="已放行待回执", detail="当前未登记实施或验收记录")
        try:
            if checked_path(mod["receipt"]).exists():
                row["receiptPresent"] = True
                require(mid in scope, "当前裁决未放行该模块")
                receipt = read_object(read_bytes(mod["receipt"]))
                require(receipt.get("module") == mid, "回执所属模块不符")
                ref_hash = receipt.get("approvalSha256")
                require(isinstance(ref_hash, str) and re.fullmatch(r"[0-9a-f]{64}", ref_hash), "无有效裁决 SHA-256")
                bound_at = approved_at
                blocked_paths = reserved
                if ref_hash != approval_hash or "approvalPath" in receipt:
                    default_archive = Path(plan["approval"]).parent / "归档" / (ref_hash + ".json")
                    path = receipt.get("approvalPath", default_archive.as_posix())
                    original = read_bytes(path)
                    require(digest(original) == ref_hash, "历史裁决文件与回执绑定的 SHA-256 不符")
                    overall, _, ids, bound_at = approval_record(original, mods, choices, baselines, len(plan["documents"]))
                    require(overall == "approved" and mid in ids, "原裁决未放行该模块")
                    require(bound_at <= approved_at, "原裁决记录晚于当前裁决")
                    blocked_paths = reserved | {checked_path(path)}
                    row["approvalRecord"] = path
                if receipt.get("status") in ("in_progress", "blocked"):
                    blocked = receipt["status"] == "blocked"
                    field = "reason" if blocked else "workItem"
                    strings(receipt, "owner", "updatedAt", field)
                    require(record_time(receipt["updatedAt"]) >= bound_at, "工作记录早于其绑定的裁决")
                    row.update(status="已阻塞" if blocked else "进行中",
                               detail=f'{receipt["owner"]} · {receipt[field]} · {receipt["updatedAt"]}')
                else:
                    evidence = verify_receipt(receipt, mid, aids, bound_at, blocked_paths)
                    row.update(status="已实现且已验收", detail=f'{receipt["reviewer"]} · {receipt["reviewedAt"]}', evidence=evidence)
                    completed.add(mid)
        except (ValueError, OSError) as exc:
            row.update(status="回执待复核", detail=str(exc))
            data["issues"].append(f"{mid} · {exc}")
        data["modules"].append(row)
    for req in plan["requirements"]:
        found = [p for p, text in doc_texts.items() if all(
            re.search(r"(?<![A-Za-z0-9_])" + re.escape(token) + r"(?![A-Za-z0-9_])", text)
            for token in (req["id"], req["acceptance"]))]
        status = "已验收" if req["module"] in completed else ("已起草" if found else "待定位")
        data["requirements"].append({**req, "status": status, "sources": found})
    if data["approvalValid"]:
        data["summary"] = f"已记录正式裁决，明确放行 {len(scope)} 个模块。已通过的设计裁决 {sum(s == '已批准' for s in choices.values())}/{len(choices)} 项。"
    elif data["gate"] == "已驳回":
        data["summary"] = "设计基线已驳回，实施范围等待重新裁决。"
    elif data["gate"] == "裁决待复核":
        data["summary"] = "裁决记录未通过核验，当前无有效放行范围。"
    else:
        data["summary"] = "设计基线等待裁决，当前无获准实施的模块。"


def verify_receipt(receipt, mid, aids, approved_at, reserved):
    require(receipt.get("status") == "accepted", "未知的回执结论")
    require(review_time(receipt) >= approved_at, "验收时间早于裁决时间")
    evidence = indexed(receipt.get("evidence"), "path", "工程证据")
    tests = {}
    resolved = set()
    for path, artifact in evidence.items():
        kind = artifact.get("kind")
        require(kind in ("implementation", "test-result"), f"未知证据类型 {path}")
        target = checked_path(path)
        require(target not in reserved and not target.is_relative_to(HERE)
                and target not in resolved, f"证据引用计划、裁决、回执、监控文件或重复文件 {path}")
        resolved.add(target)
        require(target.is_file() and target.stat().st_size > 0, f"缺少有效证据 {path}")
        if kind == "test-result":
            raw = read_bytes(path)
            actual = digest(raw)
        else:
            require(target.suffix.lower() not in (".md", ".rst", ".txt", ".doc", ".docx", ".pdf", ".log"),
                    f"实施证据需要指向工程实现文件 {path}")
            with target.open("rb") as f:
                h = hashlib.sha256()
                for chunk in iter(lambda: f.read(1024 * 1024), b""):
                    h.update(chunk)
            actual = h.hexdigest()
        require(artifact.get("sha256") == actual, f"证据 SHA-256 不符 {path}")
        if kind == "test-result":
            result = read_object(raw)
            require(result.get("module") == mid, f"测试结果所属模块不符 {path}")
            cases = indexed(result.get("checks"), "id", "测试结果条目")
            for case in cases.values():
                strings(case, "test", "observed")
                require(case.get("status") == "passed", f"测试记录未通过 {case['id']}")
            tests[path] = cases
    checks = indexed(receipt.get("checks"), "id", "回执验收项")
    require(set(checks) == set(aids), "验收项与计划不完全一致")
    for aid, check in checks.items():
        refs = check.get("evidence")
        require(check.get("status") == "passed" and isinstance(refs, list) and
                all(isinstance(p, str) and p in evidence for p in refs), f"{aid} 的结论或证据引用无效")
        require(any(evidence[p]["kind"] == "implementation" for p in refs)
                and any(aid in tests.get(p, {}) for p in refs), f"{aid} 缺少实现文件或对应的通过测试结果")
    return [{"path": p, "kind": obj["kind"]} for p, obj in evidence.items()]


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("--baselines", action="store_true", help="打印当前计划及文档的 SHA-256 映射")
    args = parser.parse_args()
    if args.baselines:
        plan = read_object(read_bytes(PLAN))
        validate_plan(plan)
        print(json.dumps({p: digest(read_bytes(p)) for p in [PLAN, *(d["path"] for d in plan["documents"])]},
                         indent=2, ensure_ascii=False))
        return 0
    data = snapshot()
    js = "window.MAILUO_PROGRESS = " + json.dumps(data, ensure_ascii=True, indent=2) + ";\n"
    temp_path = None
    try:
        with tempfile.NamedTemporaryFile(mode="w", encoding="ascii", newline="\n", dir=HERE, delete=False) as f:
            temp_path = Path(f.name)
            f.write(js)
        os.replace(temp_path, HERE / "snapshot.js")
    finally:
        if temp_path:
            temp_path.unlink(missing_ok=True)
    print(data["summary"])
    for issue in data["issues"]:
        print(f"  [待处理] {issue}")
    print(f"已更新 {HERE / 'index.html'} 的快照。")
    return int(bool(data["issues"]))


if __name__ == "__main__":
    try:
        sys.exit(main())
    except (OSError, ValueError, RuntimeError) as error:
        print(f"检测失败：{error}", file=sys.stderr)
        sys.exit(2)
