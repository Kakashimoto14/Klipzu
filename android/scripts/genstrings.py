import sys, os, re
src, resdir = sys.argv[1], sys.argv[2]
rows=[]; seen=set()
for i,line in enumerate(open(src, encoding='utf-8')):
    line=line.rstrip('\n')
    if not line.strip() or line.startswith('#'): continue
    parts=line.split('\t')
    if len(parts)!=3: sys.exit(f"bad line {i+1}: {line!r}")
    if parts[0] in seen: sys.exit(f"duplicate {parts[0]}")
    seen.add(parts[0]); rows.append(parts)
def esc(t):
    t=t.replace('&','&amp;').replace('<','&lt;').replace('>','&gt;')
    t=t.replace('\\','\\\\').replace("'", "\\'").replace('"','\\"')
    if t.startswith('@') or t.startswith('?'): t='\\'+t
    return t
def write(d, col, note):
    os.makedirs(d, exist_ok=True)
    with open(os.path.join(d,'strings.xml'),'w',encoding='utf-8') as f:
        f.write('<?xml version="1.0" encoding="utf-8"?>\n')
        f.write(f'<!-- {note} Generated from android/strings.tsv by android/scripts/genstrings.py: edit the TSV, not this file. -->\n')
        f.write('<resources>\n')
        for r in rows:
            n=r[0]; v=r[col]
            fmt = re.search(r'%\d\$', v)
            extra=' formatted="true"' if fmt else ''
            tr = ' translatable="false"' if (col==1 and n=='app_name') else ''
            if col==2 and n=='app_name': continue
            f.write(f'    <string name="{n}"{tr}>{esc(v)}</string>\n')
        f.write('</resources>\n')
write(os.path.join(resdir,'values'),1,'English.')
write(os.path.join(resdir,'values-fil'),2,'Filipino.')
write(os.path.join(resdir,'values-tl'),2,'Filipino (older phones ask for "tl").')
print(len(rows),"strings")
