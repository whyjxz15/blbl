#!/usr/bin/env python3
"""Decide whether this branch's CI run should upload the four installable APKs."""
import json
import os
import subprocess
from urllib.parse import urlencode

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


def previous_runs(repo, branch, current_run_id):
    """Count every Actions run on this branch, including PR and other workflows.

    Run IDs are repository-wide, unlike workflow-specific run numbers; reruns keep
    their original ID and therefore do not create a new run in the interval.
    """
    page = 1
    while True:
        query = urlencode({'branch': branch, 'per_page': 100, 'page': page})
        data = api(f'repos/{repo}/actions/runs?{query}')
        runs = data['workflow_runs']
        for run in runs:
            if run['id'] < current_run_id:
                yield run
        if len(runs) < 100:
            break
        page += 1


def run_jobs(repo, run_id):
    """Read all jobs, including a later page if GitHub adds matrix jobs."""
    jobs = []
    page = 1
    while True:
        current = api(f"repos/{repo}/actions/runs/{run_id}/jobs?per_page=100&page={page}")['jobs']
        jobs.extend(current)
        if len(current) < 100:
            return jobs
        page += 1


def main():
    event = os.environ['GITHUB_EVENT_NAME']
    forced = os.environ.get('PACKAGE_REQUESTED') == 'true'
    if event == 'workflow_dispatch' or forced:
        due = True
    else:
        repo = os.environ['GITHUB_REPOSITORY']
        branch = os.environ.get('GITHUB_HEAD_REF') or os.environ['GITHUB_REF_NAME']
        run_id = int(os.environ['GITHUB_RUN_ID'])
        previous = []
        for run in previous_runs(repo, branch, run_id):
            jobs = run_jobs(repo, run['id'])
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
