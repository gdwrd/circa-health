"""Builds the mockup pages: python docs/design/m3/build.py

For every src/<name>.html it writes self-contained pages (kit.css and kit.js inlined) next to this file:
  first line "<!-- cx: phone · title: T -->"  ->  <name>.html (two phone frames, light and dark) and <name>.full.html
  first line "<!-- cx: sheet · title: T -->"  ->  <name>.html (one sheet with a light/dark switch)
An <aside class="cx-notes">…</aside> in a fragment is moved under the frames (reviewer notes).
A page takes ?pal=yours|blue|green|circa, ?len=device|full, ?mode=light|dark and #open (opens every expander).
"""
import re
import sys
from pathlib import Path

HERE = Path(__file__).resolve().parent
FONTS = ('<link rel="preconnect" href="https://fonts.googleapis.com"><link rel="preconnect" href="https://fonts.gstatic.com" crossorigin>'
         '<link rel="stylesheet" href="https://fonts.googleapis.com/css2?family=Google+Sans+Flex:wght,ROND@1..1000,0..100'
         '&family=Roboto+Flex:wght@100..1000&family=Material+Symbols+Rounded:opsz,wght,FILL,GRAD@24,400,0..1,0&display=block">')

# Page chrome only: shown inside a chat thread 728 px wide, so no background, border or side padding outside the frames.
PAGE_CSS = """
html,body{margin:0;padding:0}
.cx-page{max-width:712px;margin:0 auto;font-family:var(--font-sans,system-ui);color:var(--foreground,#111)}
.cx-ctl{display:flex;flex-wrap:wrap;gap:8px 20px;align-items:center;margin:0 0 14px;font-size:13px;line-height:18px}
.cx-ctl>div{display:flex;flex-wrap:wrap;align-items:center;gap:6px}
.cx-ctl button{font:inherit;color:inherit;height:28px;padding:0 12px;border-radius:14px;border:1px solid var(--border,rgba(128,128,128,.35));background:none;cursor:pointer}
.cx-ctl button[aria-pressed="true"]{background:var(--secondary,rgba(128,128,128,.15));font-weight:600}
.cx-pair{display:flex;flex-wrap:wrap;gap:20px;justify-content:center;padding:1px}
.cx-sysframe{border-radius:28px;padding:1px 0 28px;background:var(--md-surface);overflow:hidden}
.cx-notes{margin:18px 0 0;font-size:13px;line-height:19px}
.cx-notes ul{margin:0;padding-left:18px}
.cx-notes li{margin:0 0 4px}
"""
PAGE_JS = """
(() => {
  const page = document.querySelector('.cx-page');
  const set = (k, v) => {
    if (k === 'pal' || k === 'len') page.dataset[k] = v;
    if (k === 'mode') page.querySelectorAll('.cx-sysframe').forEach(s => { s.classList.remove('light', 'dark'); s.classList.add(v); });
    page.querySelectorAll('.cx-ctl button').forEach(b => { if (b.value.startsWith(k + '=')) b.setAttribute('aria-pressed', b.value === k + '=' + v); });
  };
  page.querySelectorAll('.cx-ctl button').forEach(b => b.addEventListener('click', () => set(...b.value.split('='))));
  new URLSearchParams(location.search).forEach((v, k) => { if (/^(pal|len|mode)$/.test(k) && /^[a-z]+$/.test(v)) set(k, v); });
  const sc = [...page.querySelectorAll('.cx-scroll')]; let lock = false;      // scrolling one frame scrolls the other
  sc.forEach(a => a.addEventListener('scroll', () => { if (lock) return; lock = true; sc.forEach(b => { if (b !== a) b.scrollTop = a.scrollTop; }); requestAnimationFrame(() => { lock = false; }); }));
})();
"""
STATUS = ('<div class="cx-statusbar"><span>19:40</span><span><i class="cx-ic fill">signal_cellular_alt</i>'
          '<i class="cx-ic fill">battery_5_bar</i></span></div>')


def group(label: str, key: str, options: list[tuple[str, str]], chosen: str) -> str:
    buttons = ''.join(f'<button type="button" value="{key}={v}" aria-pressed="{"true" if v == chosen else "false"}">{t}</button>' for v, t in options)
    return f'<div role="group" aria-label="{label}"><span>{label}</span>{buttons}</div>'


def page(title: str, kind: str, body: str, notes: str, length: str, css: str, js: str) -> str:
    controls = group('Wallpaper', 'pal', [('yours', 'Yours'), ('blue', 'Blue'), ('green', 'Green'), ('circa', 'Circa')], 'yours')
    if kind == 'phone':
        controls += group('Frames', 'len', [('device', 'Device'), ('full', 'Full length')], length)
        frames = [f'<div class="cx-phone {mode}"><div class="cx-scroll">{STATUS}\n{body}\n</div></div>' for mode in ('light', 'dark')]
        main = '<div class="cx-pair">\n' + '\n'.join(frames) + '\n</div>'
    else:
        controls += group('Theme', 'mode', [('light', 'Light'), ('dark', 'Dark')], 'light')
        main = '<div class="cx-sysframe light">\n' + body + '\n</div>'
    if notes:
        main += '\n<div class="cx-notes">' + notes + '</div>'
    return (f'<!DOCTYPE html>\n<html lang="en"><head><meta charset="utf-8"><meta name="viewport" content="width=device-width, initial-scale=1">\n'
            f'<title>Circa · {title}</title>\n{FONTS}\n<style>\n{css}{PAGE_CSS}</style></head>\n<body>\n'
            f'<div class="cx-page" data-pal="yours" data-len="{length}">\n<div class="cx-ctl">{controls}</div>\n{main}\n</div>\n'
            f'<script>\n{js}{PAGE_JS}</script>\n</body></html>\n')


def main() -> None:
    css = (HERE / 'kit.css').read_text(encoding='utf-8')
    js = (HERE / 'kit.js').read_text(encoding='utf-8')
    assert '</script' not in js and '</style' not in css
    for src in sorted((HERE / 'src').glob('*.html')):
        if sys.argv[1:] and src.stem not in sys.argv[1:]:   # build.py sleep body: only those fragments
            continue
        text = src.read_text(encoding='utf-8')
        head = re.match(r'\s*<!--\s*cx:\s*(phone|sheet)\s*(?:·\s*title:\s*(.*?))?\s*-->', text)
        assert head, f'{src.name}: first line must be <!-- cx: phone · title: … --> or <!-- cx: sheet · title: … -->'
        kind, title = head.group(1), head.group(2) or src.stem
        notes = ''.join(re.findall(r'<aside class="cx-notes">(.*?)</aside>', text, re.S)).strip()
        body = re.sub(r'<aside class="cx-notes">.*?</aside>\s*', '', text[head.end():], flags=re.S).strip()
        assert not re.search(r'\sid\s*=', body), f'{src.name}: no ids, every fragment is rendered twice'
        outs = {f'{src.stem}.html': 'device'}
        if kind == 'phone':
            outs[f'{src.stem}.full.html'] = 'full'
        for name, length in outs.items():
            out, new = HERE / name, page(title, kind, body, notes, length, css, js).encode('utf-8')
            same = out.exists() and out.read_bytes() == new
            if not same:
                out.write_bytes(new)
            print(('unchanged ' if same else 'written   ') + name)


if __name__ == '__main__':
    main()
