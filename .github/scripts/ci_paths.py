#!/usr/bin/env python3
"""Choose CI jobs conservatively from NUL-delimited git diff paths."""
import os
import subprocess

JOBS = frozenset({'jvm', 'android', 'web', 'ios'})


def classify(paths):
    jobs = set()
    for path in paths:
        if path.startswith('docs/') or path in {'README.md', 'PRODUCT_SPEC.md'}:
            continue
        # Build descriptors and automation can change any target's dependency graph.
        if path.endswith('/module.yaml'):
            return JOBS
        if path.startswith('androidApp/') or path.startswith('shared/schemas@android/'):
            jobs.add('android')
        elif path.startswith('iosApp/') or path.startswith(('shared/test@ios/', 'shared/schemas@ios')):
            jobs.add('ios')
        elif path.startswith(('desktopApp/', 'shared/test@jvm/', 'shared/schemas@jvm/')):
            jobs.add('jvm')
        elif path.startswith('webApp/'):
            jobs.add('web')
        else:
            return JOBS
    return jobs


def changed_paths(base, head):
    # Disabling rename detection reports both the deleted and the added path.
    output = subprocess.check_output(['git', 'diff', '--no-renames', '--name-only', '-z',
                                      f'{base}...{head}', '--'])
    return [os.fsdecode(path) for path in output.split(b'\0') if path]


def main():
    if os.environ['EVENT_NAME'] != 'pull_request':
        jobs = JOBS
    else:
        try:
            paths = changed_paths(os.environ['BASE_SHA'], os.environ['HEAD_SHA'])
            # An empty diff may indicate an unexpected event or diff failure.
            jobs = classify(paths) if paths else JOBS
        except (OSError, subprocess.CalledProcessError, KeyError):
            jobs = JOBS
    with open(os.environ['GITHUB_OUTPUT'], 'a', encoding='utf-8') as output:
        for job in sorted(JOBS):
            print(f'{job}={str(job in jobs).lower()}', file=output)


if __name__ == '__main__':
    main()
