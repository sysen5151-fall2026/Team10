"""Regression tests for Table 19. Optional argument: directory of native .sim files."""
import csv
import hashlib
import json
from pathlib import Path
import sys
from tempfile import TemporaryDirectory
import unittest
from unittest.mock import patch

import check_mop1 as model

EXPORTS = {
    'MS1': ('333273', '63f00ffad7e0fb1cd73ba92b84842d4b610b01db203e4188d3ac7b173f2d3dc7'),
    'MS2': ('333274', '1cee1bb8111af03b9f17e18cbc077936ad0feeef8d3ac0f493042f979bab291c'),
}


def compare_export(directory, name):
    artifact, digest = EXPORTS[name]
    path = directory / f'{name}_{artifact}.sim'
    data = path.read_bytes()
    if hashlib.sha256(data).hexdigest() != digest:
        raise ValueError(f'{name}: unexpected export for Project 814 artifact {artifact}')
    events = json.loads(data)['events']
    pairs = sorted(events['actionDurations']['raw'])
    columns = [times for _, times in pairs] + [events['simDuration']['raw']]
    if any(len(values) != 100 for values in columns):
        raise ValueError(f'{name}: expected 100 observations per series')
    with (model.BASE / f'{name}.csv').open(newline='') as source:
        rows = csv.reader(source)
        if next(rows) != ['iteration', *[str(k) for k, _ in pairs], 'total_ms']:
            raise ValueError(f'{name}: unexpected action IDs')
        for i, (row, values) in enumerate(zip(rows, zip(*columns), strict=True), 1):
            if row[0] != str(i) or tuple(map(float, row[1:])) != values:
                raise ValueError(f'{name}: source mismatch at iteration {i}')
    print(f'{name} / {artifact}: {len(columns)*100} timing values match the export')


class TimingTests(unittest.TestCase):
    def test_invalid_evidence(self):
        with (model.BASE / 'MS2.csv').open(newline='') as source:
            rows = list(csv.reader(source))
        for index, value, message in [(0, '2', 'malformed iteration'),
                                      (1, 'nan', 'invalid duration'),
                                      (2, '-1', 'invalid duration'),
                                      (-1, '0', 'timing mismatch')]:
            with self.subTest(value=value), TemporaryDirectory() as tmp:
                modified = [row.copy() for row in rows]
                modified[1][index] = value
                with (Path(tmp) / 'MS2.csv').open('w', newline='') as dest:
                    csv.writer(dest).writerows(modified)
                with patch.object(model, 'BASE', Path(tmp)):
                    with self.assertRaisesRegex(ValueError, message):
                        model.check('MS2', [307140, 307142, 307143, 307145, 307146, 307147],
                                    (1.3079, 2.0470, 0.3327, 2.6127, 2.7962))


if __name__ == '__main__':
    if len(sys.argv) == 2 and not sys.argv[1].startswith('-'):
        directory = Path(sys.argv.pop())
        for name in EXPORTS:
            compare_export(directory, name)
    unittest.main()
