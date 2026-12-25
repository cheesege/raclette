import pytest

from scan_pii import luhn, scan_text

# 測試用的號碼在執行時才組出來，避免測試檔本身被當成個資
VISA_TEST = "4111" + "1111" * 3


def kinds(text: str) -> list[tuple[str, str]]:
    return [(f.level, f.kind) for f in scan_text(text)]


def test_luhn() -> None:
    assert luhn(VISA_TEST)
    assert not luhn(VISA_TEST[:-1] + "2")


@pytest.mark.parametrize(
    "text",
    [
        f"卡號 {VISA_TEST}",
        "卡號" + "-".join(VISA_TEST[i : i + 4] for i in range(0, 16, 4)) + "刷卡",
        "帳號" + "8123456" + "70123" + "已轉出",
        "身分證 " + "A" + "1" + "23456789",
        "電話 " + "09" + "12-345-678",
        "請回信到 someone" + "@" + "gmail.com",
    ],
)
def test_errors(text: str) -> None:
    assert any(level == "error" for level, _ in kinds(text)), text


@pytest.mark.parametrize(
    "text",
    [
        "實體帳號 0000000***1234",
        "訂單編號 PX0000000000000000AB",
        "交易日期 2026/10/21 12:05:33 交易金額 NT$ 1,350",
        "帳戶末五碼 12345",
        "notice@sample-bank.example",
        '{"sender": "alert@bank.com.tw", "body": "回覆 service@bank.com.tw"}',
        "uv add raclette@v0.1.0",
    ],
)
def test_allowed(text: str) -> None:
    assert kinds(text) == [], text


def test_warnings() -> None:
    assert kinds("親愛的" + "王大明" + "先生您好") == [("warning", "疑似姓名")]
    assert kinds("台北市" + "範例路100號") == [("warning", "疑似地址")]
    assert kinds("戶名：" + "王大明") == [("warning", "疑似姓名")]
    assert kinds("| 姓名 | 刪掉 |") == []
