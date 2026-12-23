#!/usr/bin/env python3
"""Expand shared SMS regex fragments into the existing local asset. No network or SMS input."""

import argparse
import hashlib
import json
import re
from collections.abc import Iterator
from pathlib import Path

RuleTemplate = tuple[str, str, int, str]  # Sender, type, priority, Java regex

ASSET = Path(__file__).resolve().parents[1] / "app/src/main/assets/sms_rules_v1.json"
NUMBER_ALTERNATIVES = r"\d{1,3}(?:,\d{3})+|\d+"
NUMBER = rf"(?:{NUMBER_ALTERNATIVES})"
NL = r"\h*\n\h*"


def bank_patterns() -> Iterator[RuleTemplate]:
    recipient = r"입금\h*계좌(?:번호)?\h+(?<recipient>\d{2,6}\*{1,6}\d{2,6}|[가-힣][가-힣*]{1,11})"
    won = rf"(?<amount>{NUMBER_ALTERNATIVES})\h*원"
    debit = rf"출금\h+{won}"
    account = r"\d{3,6}\*{1,6}\d{2,6}"
    store = r"(?=[^\r\n]*[가-힣A-Za-z])(?<store>\S[^\r\n]{1,29}?)"
    balance = rf"(?:잔액|잔고)\h*[:：]?\h*[+-]?{NUMBER}\h*원?"
    for sender, bank in (("15885000", "우리"), ("15998000", "신한")):
        header = (
            rf"(?s)^(?:\[Web발신\]\s*)?\[(?<card>{bank})(?:은행)?\]\h*"
            r"(?<date>\d{2}[/-]\d{2}\h+\d{2}:\d{2})(?::[0-5]\d)?"
        )
        for first, second in ((recipient, debit), (debit, recipient)):
            yield sender, "debit", 700, rf"{header}\s+{first}\s+{second}\s*$"
        lines = (header, account, store, rf"출금(?:{NL}|\h+){won}?", balance)
        yield sender, "expense", 700, NL.join(lines) + r"\s*$"


def merchant_patterns() -> Iterator[RuleTemplate]:
    amount = rf"(?<amount>{NUMBER})"
    won = rf"{amount}\h*원"
    balance = rf"잔액\h*[+-]?{NUMBER}\h*원"
    date_time = r"(?:0[1-9]|1[0-2])/(?:0[1-9]|[12]\d|3[01])\h+(?:[01]\d|2[0-3]):[0-5]\d"
    date = rf"(?<date>{date_time})"
    name = r"[가-힣A-Za-z*]{2,16}"
    store = r"(?<merchant>\S[^\r\n]{0,29}?)"
    terms = r"(?:일시불|\d{1,2}개월)"
    digits = r"[\d*]{4}"
    tag = rf"\({digits}\)"

    yield "15776200", "expense", 920, NL.join((
        r"(?<card>현대)\h+[\p{L}\d-]{1,16}(?:\h+[\p{L}\d-]{1,16}){0,2}\h+승인",
        name, rf"{won}\h+{terms}", date, store, rf"누적\h*{NUMBER}\h*원",
    ))
    account = r"\d{3}-\d{2}-\*{4}\d{2}"
    yield "15882100", "expense", 920, (
        rf"(?<card>농협)\h*출금\h*{won}{NL}{date}\h+{account}\h+{store}\h+{balance}"
    )
    yield "15882100", "expense", 920, (
        rf"(?<card>농협)\h*{date}\h+{account}\h+자동출금\h*{won}\({store}\)\h+{balance}"
    )
    yield "18001111", "expense", 925, NL.join((
        "금액", won, "카드", f"(?<card>하나){digits}", "회원명", name, "거래구분", terms,
        "거래시간", date, "사용처", store, "가능액", rf"{NUMBER}\h*원",
    ))
    yield "15999000", "expense", 910, (
        r"<(?<card>새마을금고)>\h*\d{3,6}\*{2,5}\d{1,4}"
        rf"\h+{store}\h+출금\h*{amount}\h*(?:원\h*)?\h+{balance}\h+{date}"
    )
    yield "15447200", "payment", 900, (
        rf"\[(?<card>신한)체크승인\]\h+{name}{tag}\h+{date}\h+\(금액\)\h*{won}\h+{store}"
    )
    yield "15447200", "payment", 855, (
        rf"(?<card>신한카드){tag}승인\h+{name}님\h+{store}\h+{won}\h+정상\h*승인(?:\h*되었습니다\.?)?"
    )
    yield "15778000", "expense", 890, (
        r"(?<card>신한)(?<date>(?:0[1-9]|1[0-2])월(?:0[1-9]|[12]\d|3[01])일(?:[01]\d|2[0-3])시[0-5]\d분)"
        r"\[\d{8,14}\]" + rf"출금\h*{won}\h+{balance}\h+{store}"
    )
    yield "15662566", "expense", 910, (
        r"(?<date>20\d{2}/" + rf"{date_time}){NL}출금\h*{won}{NL}(?:{balance}{NL})?"
        r"(?:01[016789]\d{7,8}(?=SKT|KTF|LGT|KT|LGU\+))?" + store + NL
        + r"\d{3}\*{3}\d{4,8}" + NL + r"(?<card>기업)(?:은행)?"
    )
    yield "15889955", "payment", 920, (
        rf"(?:●\h*우리카드\h+이용안내{NL})?(?<card>우리(?:카드)?){tag}체크승인{NL}{name}님{NL}"
        rf"{won}(?:\h+일시불)?{NL}{date}{NL}(?:(?:지급가능액\h*{NUMBER}\h*원|POINT\h*{NUMBER}점\h*사용){NL})?{store}"
    )
    bc = r"(?<card>(?:[가-힣A-Za-z]{2,8}BC|BC바로))" + rf"{tag}{NL}{won}\h+"
    member = NL + r"(?:\{\{[A-Za-z_]{1,24}\}\}" + rf"{NL})?{name}님{NL}"
    yield "15884000", "expense", 910, f"{bc}체크{member}{date}{NL}{store}"
    yield "15884000", "expense", 900, rf"{bc}사용{member}{terms}{NL}{date}{NL}총누적{NL}{NUMBER}\h*원{NL}{store}"
    yield "15881600", "expense", 875, (
        rf"(?<card>NH(?:농협)?카드)\d\*\d\*승인{NL}{name}\h+{won}\h+체크{NL}"
        rf"NH포인트\h*{NUMBER}\h*적립예정{NL}{date}{NL}{store}"
    )
    yield "15446200", "expense", 850, NL.join((
        "출금", date, amount, "계좌", r"\d{3,9}\*{2,5}\d{1,4}", "내용", store, "메모", "잔액", rf"[+-]?{NUMBER}",
    ))


def patterns() -> Iterator[RuleTemplate]:
    yield from bank_patterns()
    for sender, kind, priority, body in merchant_patterns():
        yield sender, kind, priority, rf"(?s)\A\s*(?:\[Web발신\]\s*)?{body}\s*\z"


def captures(body: str) -> list[str]:
    # Equal-priority transfers and NH withdrawals differ by named capture order.
    return re.findall(r"\(\?<(\w+)>", body)


def expand(rules: dict) -> list[str]:
    seen = set()
    changes = []
    for sender, kind, priority, body in patterns():
        group = rules[sender][kind]
        names = captures(body)
        candidates = [
            key for key, rule in group.items()
            if rule["priority"] == priority and captures(rule["bodyRegex"]) == names
        ]
        if len(candidates) != 1 or candidates[0] in seen:
            raise ValueError(f"Expected one distinct rule for {sender}/{kind}/{priority} {names}")
        key = candidates[0]
        rule = group[key]
        parts = (
            sender, kind, body, rule["amountGroup"], rule["storeGroup"],
            rule["cardGroup"], rule["dateGroup"], str(rule["version"]),
        )
        new_key = hashlib.sha256("|".join(parts).encode()).hexdigest()[:24]
        if new_key != key or rule["bodyRegex"] != body:
            if new_key != key and new_key in group:
                raise ValueError(f"Duplicate rule key for {sender}/{kind}/{new_key}")
            rule["bodyRegex"] = body
            rules[sender][kind] = {new_key if k == key else k: v for k, v in group.items()}
            changes.append(f"{sender}/{kind}/{key} -> {new_key}")
        seen.add(new_key)
    return changes


def main() -> None:
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("--write", action="store_true", help="update only the local asset, default is check")
    args = parser.parse_args()
    original = ASSET.read_bytes()
    data = json.loads(original)
    changes = expand(data["sms_rules"])
    print(f"Shared SMS patterns: {sum(1 for _ in patterns())}, changes: {len(changes)}")
    for change in changes:
        print(change)
    if changes and not args.write:
        raise SystemExit(1)
    if changes:
        text = json.dumps(data, ensure_ascii=False, indent=2) + "\n"
        if b"\r\n" in original:
            text = text.replace("\n", "\r\n")
        ASSET.write_bytes(text.encode())


if __name__ == "__main__":
    main()
