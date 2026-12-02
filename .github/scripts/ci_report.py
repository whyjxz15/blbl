#!/usr/bin/env python3
"""汇总编译和单元测试结果，写成一个 check run，方便不下载日志也能通过 API 看到错误。"""
import glob
import json
import os
import re
import subprocess
import xml.etree.ElementTree as ET

MAX_TEXT = 60000


def read(path):
    try:
        with open(path, encoding="utf-8", errors="replace") as f:
            return f.read()
    except OSError:
        return ""


def build_errors(log):
    if not log:
        return []
    lines = log.splitlines()
    picked = []
    for i, line in enumerate(lines):
        s = line.strip()
        if s.startswith("e: "):
            picked.append(s)
        elif "What went wrong" in s:
            picked.extend(x.rstrip() for x in lines[i : i + 25])
        elif re.match(r"^> Task .* FAILED$", s):
            picked.append(s)
        elif s.startswith("ERROR:") or ("error: " in s and ".kt" in s):
            picked.append(s)
    seen, out = set(), []
    for p in picked:
        if p not in seen:
            seen.add(p)
            out.append(p)
    return out


def test_results():
    total = failed = skipped = 0
    failures = []
    for path in sorted(glob.glob("app/build/test-results/testDebugUnitTest/*.xml")):
        try:
            root = ET.parse(path).getroot()
        except ET.ParseError:
            continue
        for case in root.iter("testcase"):
            total += 1
            if case.find("skipped") is not None:
                skipped += 1
            node = case.find("failure")
            if node is None:
                node = case.find("error")
            if node is not None:
                failed += 1
                noise = ("org.junit.", "java.base/", "jdk.internal.", "org.gradle.", "sun.reflect.", "kotlin.coroutines.")
                body = [x for x in (node.text or "").strip().splitlines() if not x.strip().removeprefix("at ").startswith(noise)]
                failures.append(
                    f"### {case.get('classname')}.{case.get('name')}\n"
                    + (node.get("message") or "")[:1500]
                    + "\n```\n"
                    + "\n".join(body[:25])
                    + "\n```"
                )
    return total, failed, skipped, failures


def main():
    build_outcome = os.environ.get("BUILD_OUTCOME", "")
    test_outcome = os.environ.get("TEST_OUTCOME", "")
    build_log = read("build.log")
    test_log = read("test.log")
    total, failed, skipped, failures = test_results()

    summary = (
        f"编译：{build_outcome or '未运行'}；单元测试：{test_outcome or '未运行'}；"
        f"测试共 {total} 个，失败 {failed} 个，跳过 {skipped} 个。"
    )
    parts = [summary, ""]
    errs = build_errors(build_log)
    if build_outcome != "success":
        parts.append("## 编译错误")
        parts.extend(errs or ["（没匹配到错误行，以下是日志末尾）"])
        if not errs:
            parts.append("```\n" + "\n".join(build_log.splitlines()[-200:]) + "\n```")
    if failures:
        parts.append("## 失败的测试")
        parts.extend(failures)
    if test_outcome not in ("", "success", "skipped") and not failures:
        parts.append("## 测试任务出错")
        terrs = build_errors(test_log)
        parts.extend(terrs or ["```\n" + "\n".join(test_log.splitlines()[-200:]) + "\n```"])
    package_outcome = os.environ.get("PACKAGE_OUTCOME", "")
    publish = os.environ.get("PUBLISH", "") == "true"
    release_outcome = os.environ.get("RELEASE_OUTCOME", "")
    package_ok = package_outcome in ("", "success", "skipped")
    if not package_ok:
        package_log = read("package.log")
        parts.append("## 出包出错（编 clone 版或取出安装包时）")
        perrs = build_errors(package_log)
        parts.extend(perrs or ["```\n" + "\n".join(package_log.splitlines()[-200:]) + "\n```"])
    release_ok = (not publish) or release_outcome == "success"
    if not release_ok:
        parts.append("## 没有发布 Releases 正式版")
        parts.append(
            f"出包：{package_outcome or '未运行'}；插件打包：{os.environ.get('PLUGINS_OUTCOME') or '未运行'}；"
            f"发布：{release_outcome or '未运行'}。编译和测试都通过才会发布。"
        )
        release_log = read("release.log")
        if release_log.strip():
            parts.append("```\n" + "\n".join(release_log.splitlines()[-50:]) + "\n```")
    text = "\n".join(parts)
    if len(text) > MAX_TEXT:
        text = text[:MAX_TEXT] + "\n…（已截断）"

    ok = build_outcome == "success" and test_outcome == "success" and failed == 0 and package_ok and release_ok
    body = {
        "name": "CI 详情",
        "head_sha": os.environ["HEAD_SHA"],
        "status": "completed",
        "conclusion": "success" if ok else "failure",
        "output": {"title": summary[:250], "summary": summary, "text": text},
    }
    with open("ci_report.json", "w", encoding="utf-8") as f:
        json.dump(body, f, ensure_ascii=False)
    subprocess.run(
        ["gh", "api", f"repos/{os.environ['GITHUB_REPOSITORY']}/check-runs", "--input", "ci_report.json", "--silent"],
        check=True,
    )
    print(summary)


if __name__ == "__main__":
    main()
