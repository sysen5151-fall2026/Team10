"""Check the exact worker fixtures and fault cases consumed by the Java integration test."""
import argparse
import json
from pathlib import Path

import yaml
from jsonschema import Draft4Validator

ROOT = Path(__file__).resolve().parents[2]


def main(directory):
    doc = yaml.safe_load((ROOT / 'contracts/api-v1.yaml').read_text())
    contract = {'$ref': '#/components/schemas/PerceptionResult', 'components': doc['components']}
    validator = Draft4Validator(contract)
    cases = json.loads((directory / 'cases.json').read_text())
    failures = 0
    for case in cases:
        result = json.loads((directory / (case['source'] + '.json')).read_text())
        if 'pointer' in case:
            *parents, field = case['pointer'].strip('/').split('/')
            node = result
            for parent in parents:
                node = node[parent]
            if 'value' in case:
                node[field] = case['value']
            else:
                node.pop(field)
        matches = validator.is_valid(result) == case['valid']
        failures += int(not matches)
        print('PASS' if matches else 'FAIL', case['name'])
    print(f'{len(cases) - failures} passed, {failures} failed')
    return int(bool(failures))


if __name__ == '__main__':
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument('--input', type=Path, default=ROOT / 'backend/target/worker-contract')
    raise SystemExit(main(parser.parse_args().input))
