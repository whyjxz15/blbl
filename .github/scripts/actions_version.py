#!/usr/bin/env python3
"""Allocate the same increasing version sequence to all repository workflows.

The last CI-only version before this sequence is merge.134. GitHub run IDs are
repository-wide and ordered, whereas run_number is local to each workflow.
"""
import os
from package_schedule import api

ANCHOR_RUN_ID = 47647641959
# Anchor baseline version paired with ANCHOR_RUN_ID so versionCode stays monotonic.
ANCHOR_VERSION = 147


def version_for_run(repo, run_id):
    if run_id <= ANCHOR_RUN_ID:
        raise ValueError("Version allocator only applies after the anchor run")
    newer = 0
    page = 1
    while True:
        data = api(f"repos/{repo}/actions/runs?per_page=100&page={page}")
        runs = data['workflow_runs']
        newer += sum(ANCHOR_RUN_ID < run['id'] < run_id for run in runs)
        if len(runs) < 100 or any(run['id'] <= ANCHOR_RUN_ID for run in runs):
            break
        page += 1
    return ANCHOR_VERSION + newer + 1


def main():
    version = version_for_run(os.environ['GITHUB_REPOSITORY'], int(os.environ['GITHUB_RUN_ID']))
    with open(os.environ['GITHUB_ENV'], 'a', encoding='utf-8') as env:
        env.write(f"VERSION_CODE={version}\nVERSION_NAME=0.1.29-merge.{version}\n")
    print(f"统一 Actions 版本：0.1.29-merge.{version}")


if __name__ == '__main__':
    main()
