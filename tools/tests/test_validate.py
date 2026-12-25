import pytest

from validate import Report, check_root, portability


@pytest.mark.parametrize(
    "regex",
    [
        r"(a+)+",
        r"(?:\s*x)*",
        r"(?:ab{1,})+",
        r"(\d+)\1",
        r"(?P<amount>\d+)",
        r"(?<amount>\d+)",
        r"(?i)abc",
        r"(?>a)",
        r"a*+",
        r"a\Z",
        r"\p{L}",
        r"[[:alpha:]]",
        r"[a-z&&[^b]]",
        r"a{x",
        r"\v",
        r"[\S]",
        r"[]a]",
        r"[^]",
    ],
)
def test_not_portable(regex: str) -> None:
    assert portability(regex), regex


@pytest.mark.parametrize(
    "regex",
    [
        r"交易約?\s*(新臺幣|新台幣|TWD|NT\$)\s*([\d,]+(?:\.\d+)?)\s*元",
        r"合作機構(?!會員)[|\s：:]*([^|\n\s：:][^|\n]*)",
        r"(?:連加[＊*－-])*",
        r"(?<=a)b(?<!c)",
        r"　\x20\{\}",
        r"a{2,}b{1,3}",
        r"(a|b)+",
    ],
)
def test_portable(regex: str) -> None:
    assert portability(regex) == [], regex


def test_repo_is_valid() -> None:
    from validate import REPO

    report = Report()
    check_root(REPO / "rules", report, provider_dirs=True)
    check_root(REPO / "conformance", report, provider_dirs=False)
    assert report.errors == []
