#!/usr/bin/env python3
"""Writes the totals of a JaCoCo XML report as Markdown, e.g. to the GitHub Actions job summary.

Usage: coverage-summary.py <jacoco-report.xml> [<output.md>]   (default output: stdout)
"""
import sys
import xml.etree.ElementTree as ET
from pathlib import Path

COUNTERS = [('INSTRUCTION', 'Instructions'), ('BRANCH', 'Branches'), ('LINE', 'Lines'), ('METHOD', 'Methods')]


def counters(element):
    return {c.get('type'): (int(c.get('missed')), int(c.get('covered'))) for c in element.findall('counter')}


def ratio(values, counter):
    missed, covered = values.get(counter, (0, 0))
    total = missed + covered
    return f"{100 * covered / total:.1f}% ({missed} missed)" if total else "-"


def summary(report):
    root = ET.parse(report).getroot()
    lines = ['## Test Coverage', '',
             'Unit and integration tests of all library modules.', '',
             '| | ' + ' | '.join(label for _, label in COUNTERS) + ' |',
             '|---|' + '---|' * len(COUNTERS)]
    total = counters(root)
    lines.append('| **Total** | ' + ' | '.join(f"**{ratio(total, c)}**" for c, _ in COUNTERS) + ' |')
    for package in sorted(root.findall('package'), key=lambda p: p.get('name')):
        values = counters(package)
        lines.append(f"| `{package.get('name').replace('/', '.')}` | " + ' | '.join(ratio(values, c) for c, _ in COUNTERS) + ' |')
    return '\n'.join(lines) + '\n'


def main(args):
    report = Path(args[0])
    text = summary(report) if report.is_file() else f"## Test Coverage\n\nNo coverage report: `{report}` does not exist.\n"
    if len(args) > 1:
        with open(args[1], 'a', encoding='utf-8') as output:
            output.write(text)
    else:
        sys.stdout.write(text)


if __name__ == '__main__':
    main(sys.argv[1:])
