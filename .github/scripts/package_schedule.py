#!/usr/bin/env python3
"""Decide whether this branch's CI run should upload the four installable APKs."""
import json
import os
import subprocess
from urllib.parse import urlencode
from datetime import datetime

UPLOAD_STEPS = frozenset({
    "Upload release APK", "Upload debug APK",
    "Upload clone release APK", "Upload clone debug APK",
})


def uploaded_all_apks(jobs):
    """A run counts as packaged only once all four uploads succeeded, even if later cancelled."""
    steps = {step['name']: step.get('conclusion') for job in jobs for step in job.get('steps', [])}
    return all(steps.get(name) == 'success' for name in UPLOAD_STEPS)


def package_due(previous_states):
    """Replay oldest to newest; a failed scheduled/forced run stays due until success."""
    count = 0
    pending = False
    for state in reversed(previous_states):
        count += 1
        pending = pending or count >= 5 or state == 'attempted'
        if state == 'success':
            count = 0
            pending = False
    return pending or count + 1 >= 5


def package_attempted(run, jobs):
    message = (run.get('head_commit') or {}).get('message', '')
    if run.get('path', '').split('@', 1)[0] == '.github/workflows/ci.yml' and (
        run['event'] == 'workflow_dispatch' or '[出包]' in message or '[发布]' in message
    ):
        return True
    steps = [step for job in jobs for step in job.get('steps', [])]
    return any(step['name'] == 'Build clone APK and collect all APKs'
               and step.get('conclusion') not in (None, 'skipped') for step in steps)


def api(path):
    result = subprocess.run(['gh', 'api', path], check=True, capture_output=True, text=True)
    return json.loads(result.stdout)


def _attempt_key(run):
    # Started timestamps are used because a rerun can happen after newer run IDs.
    started = datetime.fromisoformat(run['run_started_at'].replace('Z', '+00:00'))
    return (started, run['id'], run['run_attempt'])


def previous_attempts(repo, branch, current_run_id, current_attempt):
    """List all earlier attempts on the branch, newest first, including old-ID reruns.

    The current attempt is excluded even if it is returned in the listing. We cannot
    stop at a recent run ID: an old run may have been rerun after that run.
    """
    current = api(f'repos/{repo}/actions/runs/{current_run_id}/attempts/{current_attempt}')
    current_key = _attempt_key(current)
    attempts = []
    page = 1
    while True:
        query = urlencode({'branch': branch, 'per_page': 100, 'page': page})
        runs = api(f'repos/{repo}/actions/runs?{query}')['workflow_runs']
        for run in runs:
            # The list response has metadata for the latest attempt. Earlier attempts
            # must be fetched individually to recover their actual start times.
            latest = run.get('run_attempt', 1)
            for number in range(1, latest + 1):
                attempt = run if number == latest else api(
                    f"repos/{repo}/actions/runs/{run['id']}/attempts/{number}"
                )
                if _attempt_key(attempt) < current_key:
                    attempts.append(attempt)
        if len(runs) < 100:
            break
        page += 1
    return sorted(attempts, key=_attempt_key, reverse=True)


def run_jobs(repo, run_id, attempt):
    """Read the jobs for exactly one attempt, including later pages."""
    jobs = []
    page = 1
    while True:
        current = api(f"repos/{repo}/actions/runs/{run_id}/attempts/{attempt}/jobs?per_page=100&page={page}")['jobs']
        jobs.extend(current)
        if len(current) < 100:
            return jobs
        page += 1


def main():
    forced = os.environ.get('PACKAGE_REQUESTED') == 'true'
    if forced:
        due = True
    else:
        repo = os.environ['GITHUB_REPOSITORY']
        branch = os.environ.get('GITHUB_HEAD_REF') or os.environ['GITHUB_REF_NAME']
        run_id = int(os.environ['GITHUB_RUN_ID'])
        attempt = int(os.environ.get('GITHUB_RUN_ATTEMPT', '1'))
        previous = []
        for run in previous_attempts(repo, branch, run_id, attempt):
            jobs = run_jobs(repo, run['id'], run['run_attempt'])
            previous.append('success' if uploaded_all_apks(jobs) else
                            'attempted' if package_attempted(run, jobs) else 'none')
            # Earlier history cannot affect the interval after a complete package.
            if previous[-1] == 'success':
                break
        due = package_due(previous)
        print(f'本次之前检查了 {len(previous)} 次运行，出包状态：{previous}')
    with open(os.environ['GITHUB_OUTPUT'], 'a', encoding='utf-8') as output:
        output.write(f"package={'true' if due else 'false'}\n")
    print('本次出包：' + ('是' if due else '否'))


if __name__ == '__main__':
    main()
