"""rules/ 和 conformance/ 底下每個樣本都要和 expected 一樣"""

from pathlib import Path

import pytest

from raclette import load
from raclette.samples import load_samples, mismatches, run

REPO = Path(__file__).resolve().parents[2]
RULES, CONFORMANCE = REPO / "rules", REPO / "conformance"
CASES = [(root, s) for root in (RULES, CONFORMANCE) for s in load_samples(root)]
LOADED = {root: load(root) for root in (RULES, CONFORMANCE)}


@pytest.mark.parametrize(
    ("root", "sample"), CASES, ids=[f"{root.name}/{s.file}:{s.name}" for root, s in CASES]
)
def test_sample(root, sample) -> None:
    assert mismatches(run(LOADED[root], sample), sample.expected) == []


def test_every_rule_has_a_sample() -> None:
    for root, rules in LOADED.items():
        hit = {s.expected["rule"] for r, s in CASES if r == root and s.expected}
        assert {r.id for r in rules} - hit == set()
