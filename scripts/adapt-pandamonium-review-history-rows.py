"""2.2.219 (UX audit): History rows said "Unverified" on every row, whatever the transaction's state - the on-chain check
only runs in the detail view. In PandaMinima (HistoryScreen.sRowDetails, set by the host) a row says "Details" instead:
tap it to check inclusion on chain. Pandamonium and BlackBear keep "Unverified" unchanged.
Runs last in adapt-pandamonium-direct.py.
"""
from pathlib import Path

ROW_OLD = 'Language.setText(h.right, "Unverified");'
ROW_NEW = ('Language.setText(h.right, sRowDetails ? Language.msg(l10n_nft_details) : "Unverified");   '
           '// 2.2.219: PandaMinima - the check is in the detail view')
FIELD_OLD = '    public NodeApi node() { return node; }'
FIELD_NEW = ('    /** 2.2.219: set by the PandaMinima host - rows say "Details" (the check runs in the detail view). */\n'
             '    public static volatile boolean sRowDetails;\n\n'
             '    public NodeApi node() { return node; }')


def adapt(root):
    p = root/'history/src/main/java/com/eurobuddha/history/HistoryScreen.java'
    s = p.read_text()
    for old, new in ((ROW_OLD, ROW_NEW), (FIELD_OLD, FIELD_NEW)):
        assert s.count(old) == 1, ('History source drift', old, s.count(old))
        s = s.replace(old, new)
    p.write_text(s)


if __name__ == '__main__':
    import sys
    adapt(Path(sys.argv[1]))
