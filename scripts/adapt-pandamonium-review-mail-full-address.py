"""2.2.224 (UX audit, owner rule "never truncate addresses"): Mail cut the other side's mail address to one line with
"..." in the conversation header, and in the inbox row of a contact with no name (the row shows the address). In
PandaMinima the host sets MainActivity.sFullIds (IntegratedApps.initialize) and both lines wrap to show the whole
address. Pandamonium and BlackBear are unchanged (the flag stays false).
Runs last in adapt-pandamonium-direct.py.
"""
from pathlib import Path

EDITS = (
    ('public class MainActivity extends AppCompatActivity {\n',
     'public class MainActivity extends AppCompatActivity {\n'
     '    /** 2.2.224: set by the PandaMinima host - mail addresses wrap, never cut to one line. */\n'
     '    public static volatile boolean sFullIds;\n'),
    ('nm.setSingleLine(true); nm.setEllipsize(android.text.TextUtils.TruncateAt.END);',
     'if (!sFullIds) { nm.setSingleLine(true); nm.setEllipsize(android.text.TextUtils.TruncateAt.END); }'),
    ('sub.setSingleLine(true); sub.setEllipsize(android.text.TextUtils.TruncateAt.END);',
     'if (!sFullIds) { sub.setSingleLine(true); sub.setEllipsize(android.text.TextUtils.TruncateAt.END); }'),
)


def adapt(root):
    p = root/'mail/src/main/java/com/eurobuddha/mail/MainActivity.java'
    s = p.read_text()
    for old, new in EDITS:
        assert s.count(old) == 1, ('Mail source drift', old, s.count(old))
        s = s.replace(old, new)
    p.write_text(s)


if __name__ == '__main__':
    import sys
    adapt(Path(sys.argv[1]))
