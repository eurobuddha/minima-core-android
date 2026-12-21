"""2.2.225 (UX audit, owner rule "never truncate"): NFT Wallet's coin detail cut every state value over 120 characters
to 117 + "...", including keys, hashes and addresses kept in state (two keys = 130 characters). In PandaMinima
(Util.sFullIds, set by the host) a value is shown whole unless it is an embedded image or longer than 4096 characters;
the copy button always copied the whole value. Pandamonium and BlackBear unchanged.
Runs after adapt-pandamonium-review-full-ids.py (it uses Util.sFullIds).
"""
from pathlib import Path

OLD = 'CharSequence shown = data.length() > 120 ? data.substring(0, 117) + "…" : data;'
NEW = ('CharSequence shown = data.length() > 120 && !(Util.sFullIds && !embedded && data.length() <= 4096)   '
       '// 2.2.225: PandaMinima - whole values\n'
       '                        ? data.substring(0, 117) + "…" : data;')


def adapt(root):
    p = root/'NFTwallet/src/main/java/com/eurobuddha/nftwallet/CoinDetailDialog.java'
    s = p.read_text()
    assert s.count(OLD) == 1, ('NFT Wallet source drift', s.count(OLD))
    p.write_text(s.replace(OLD, NEW))


if __name__ == '__main__':
    import sys
    adapt(Path(sys.argv[1]))
