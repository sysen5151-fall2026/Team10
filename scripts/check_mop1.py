"""Recompute the two archived Innoslate MOP.1 campaigns using milliseconds."""
import csv
import math
import statistics
from pathlib import Path

BASE = Path(__file__).resolve().parents[1] / 'verification' / 'mop1'


def check(name, actions, expected):
    times = []
    with (BASE / (name + '.csv')).open(newline='') as source:
        reader = csv.reader(source)
        if next(reader) != ['iteration', *map(str, actions), 'total_ms']:
            raise ValueError(f'{name}: unexpected action IDs')
        for index, row in enumerate(reader, 1):
            if len(row) != len(actions) + 2 or int(row[0]) != index:
                raise ValueError(f'{name}: malformed iteration {index}')
            *spans, total = map(float, row[1:])
            if not all(math.isfinite(x) and x >= 0 for x in [*spans, total]):
                raise ValueError(f'{name}: invalid duration at {index}')
            if name == 'MS1':
                elapsed = sum(spans)
            else:
                accept, detect, area, risk, display, join = spans
                elapsed = accept + max(detect, area) + join + risk + display
            if abs(elapsed - total) > 1e-6:
                raise ValueError(f'{name}: timing mismatch at {index}')
            times.append(total / 1000)
    if len(times) != 100:
        raise ValueError(f'{name}: expected 100 runs')
    stats = (min(times), statistics.mean(times), statistics.stdev(times),
             sorted(times)[94], max(times))
    if any(abs(x - ref) > 0.000051 for x, ref in zip(stats, expected)):
        raise ValueError(f'{name}: report statistics differ: {stats}')
    print(name, 'min/mean/SD/P95/max (s)', *(f'{x:.4f}' for x in stats),
          'within 7s:', sum(x <= 7 for x in times))
    return stats[1]


if __name__ == '__main__':
    serial = check('MS1', range(307131, 307136),
                   (1.6345, 2.2386, 0.3404, 2.8205, 2.9795))
    parallel = check('MS2', [307140, 307142, 307143, 307145, 307146, 307147],
                     (1.3079, 2.0470, 0.3327, 2.6127, 2.7962))
    print(f'Modeled mean reduction: {(1 - parallel / serial):.2%}')
