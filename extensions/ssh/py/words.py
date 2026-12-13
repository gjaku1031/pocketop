"""글은 기기의 언어로 (규격 4.2 의 LANG, 사람의 셸에서는 앱이 준 DECK_LANG)"""
import os

KO = next((v for v in map(os.environ.get, ("DECK_LANG", "LC_ALL", "LC_MESSAGES", "LANG")) if v), "").startswith("ko")


def t(ko, en):
    return ko if KO else en
