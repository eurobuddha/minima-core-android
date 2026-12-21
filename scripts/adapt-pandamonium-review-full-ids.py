"""2.2.223 (UX audit, owner rule "never truncate addresses"): seven bundled apps shortened every address, token id,
coin id, txpow id and key they showed (0x12345678..ABCDEF) through one helper each. In PandaMinima the host sets
<helper class>.sFullIds (IntegratedApps.initialize) and the helper returns the id in full. Pandamonium and BlackBear
are unchanged (the flag stays false). History's Util.shorten already returns the full id.
Runs last in adapt-pandamonium-direct.py.
"""
from pathlib import Path

FIELD = ('    /** 2.2.223: set by the PandaMinima host - ids are shown in full, never shortened. */\n'
         '    public static volatile boolean sFullIds;\n\n')

# (file, old, new): old must occur exactly once; new keeps old and adds the flag check.
EDITS = []
for f in ('atelier/src/main/java/com/eurobuddha/statenft/Util.java',
          'salon/src/main/java/com/eurobuddha/salon/Util.java',
          'utxo/src/main/java/com/eurobuddha/utxo/Util.java',
          'NFTwallet/src/main/java/com/eurobuddha/nftwallet/Util.java'):
    EDITS.append((f, '    public static String shorten(String s) {\n        if (s == null) return "";\n',
                  FIELD + '    public static String shorten(String s) {\n        if (s == null) return "";\n'
                  '        if (sFullIds) return s;\n'))
EDITS.append(('blockexplorer/src/main/java/com/eurobuddha/blockexplorer/Util.java',
              '    public static String shorten(String id) {\n        if (id == null) return "";\n        String s = id.trim();\n',
              FIELD + '    public static String shorten(String id) {\n        if (id == null) return "";\n'
              '        String s = id.trim();\n        if (sFullIds) return s;\n'))
EDITS.append(('terminalide/src/main/java/com/eurobuddha/terminalide/txn/TxnView.java',
              '    private static String shorten(String hex) {\n        return hex.length() > 18',
              FIELD + '    private static String shorten(String hex) {\n        if (sFullIds) return hex;\n'
              '        return hex.length() > 18'))
EDITS.append(('terminalide/src/main/java/com/eurobuddha/terminalide/ide/ScriptsView.java',
              '    private static String shorten(String addr) {\n        return addr.length() > 14',
              FIELD + '    private static String shorten(String addr) {\n        if (sFullIds) return addr;\n'
              '        return addr.length() > 14'))


def adapt(root):
    for f, old, new in EDITS:
        p = root/f
        s = p.read_text()
        assert s.count(old) == 1, ('full-ids source drift', f, s.count(old))
        p.write_text(s.replace(old, new))


if __name__ == '__main__':
    import sys
    adapt(Path(sys.argv[1]))
