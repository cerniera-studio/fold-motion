"""Reads a SurfaceFlinger layers trace (every frame Android composed) and says whether the main screen
was ever seen uncovered as it opened. Covered: Fold Motion's fully opaque windows, together, are the
whole display. A page: an app's own window, filling at least a fifth of it, with something drawn."""
import collections, os, sys
from perfetto.trace_processor import TraceProcessor, TraceProcessorConfig
shell = os.environ.get('TPS')
tp = TraceProcessor(trace=sys.argv[1], config=TraceProcessorConfig(bin_path=shell) if shell else TraceProcessorConfig())
q = lambda s: list(tp.query(s))
snaps = {r.id: r.ts for r in q("select id, ts from surfaceflinger_layers_snapshot order by ts")}
disp = collections.defaultdict(lambda: collections.defaultdict(dict))
for r in q("select s.id s, a.key k, a.display_value v from surfaceflinger_layers_snapshot s join args a using(arg_set_id) where a.key like 'displays%'"):
    i, _, k = r.k.partition('.'); disp[r.s][i][k] = r.v
lay = collections.defaultdict(lambda: collections.defaultdict(dict))
for r in q("""select l.id i, l.snapshot_id s, a.key k, a.display_value v from surfaceflinger_layer l join args a using(arg_set_id)
  where a.key in ('name','is_opaque','flags','id','parent','color.a','active_buffer.width') or a.key like 'screen_bounds%'"""):
    lay[r.s][r.i][r.k] = r.v
f = lambda d, k: float(d.get(k) or 0)
rows, last, t0 = [], None, None
for s, ts in snaps.items():
    # The panel in use is the one showing layer stack 0; the other is parked on no stack at all
    use = [d for d in disp[s].values() if d.get('layer_stack') == '0' and d.get('is_virtual') != 'true']
    size = (f(use[0], 'layer_stack_space_rect.right'), f(use[0], 'layer_stack_space_rect.bottom')) if use else None
    main = bool(size and size[0] and min(size) / max(size) > .75)
    by = {l.get('id'): l for l in lay[s].values()}
    def hidden(l):
        for _ in range(60):
            if l is None: return False
            if int(l.get('flags') or 0) & 1: return True
            l = by.get(l.get('parent'))
    ours, pages, taps = [], [], []
    for l in lay[s].values():
        if not f(l, 'active_buffer.width') or hidden(l): continue
        n = str(l.get('name')); b = tuple(int(f(l, 'screen_bounds.' + e)) for e in ('left', 'top', 'right', 'bottom'))
        a = round(f(l, 'color.a'), 2)
        if 'FoldMotion' in n and b[2] - b[0] > 2: ours.append((n.split('#')[0].replace('FoldMotion', ''), b, a))
        elif '/' in n and size and a > .02 and (b[2] - b[0]) * (b[3] - b[1]) > size[0] * size[1] / 5: pages.append((n.split('/')[-1].split('#')[0], a))
    cover = None
    if main:
        W, H = size; cut = lambda v, m: min(max(v, 0), m)
        ok = [o[1] for o in ours if o[2] >= .99]
        xs = sorted({0, W, *[cut(b[k], W) for b in ok for k in (0, 2)]}); ys = sorted({0, H, *[cut(b[k], H) for b in ok for k in (1, 3)]})
        got = sum((x1 - x0) * (y1 - y0) for x0, x1 in zip(xs, xs[1:]) for y0, y1 in zip(ys, ys[1:])
                  if any(b[0] <= x0 and b[2] >= x1 and b[1] <= y0 and b[3] >= y1 for b in ok))
        cover = round(100 * got / (W * H))
    t0 = t0 or ts; t = (ts - t0) / 1e6
    rows.append((t, cover, pages))
    row = (size, cover, tuple(ours), tuple(pages))
    if row != last: print(f"{t:7.0f}ms {'main ' if main else 'cover' if size else 'none '} covered {cover}% ours {ours} pages {pages}")
    last = row
# Each stretch on the main screen that began from the cover, up to the last frame we covered
runs, run, was = [], None, False
for i, (t, c, p) in enumerate(rows):
    if c is None: run = None; was = True; continue
    if not was: continue
    if run is None: run = []; runs.append(run)
    run.append((t, c, p))
if not runs: print("NO OPENING in the trace")
for run in runs:
    upto = max([i for i, r in enumerate(run) if r[1] >= 99], default=-1)
    gaps = [(round(t - run[0][0]), c, p) for t, c, p in run[:upto + 1] if c < 99]
    last = "NEVER COVERED" if upto < 0 else f"GAPS (ms after the switch, % covered, pages): {gaps[:8]}" if gaps else f"covered from the first frame, for {run[upto][0] - run[0][0]:.0f}ms"
    if run is not runs[-1]: print("earlier opening:", last)
if runs: print(last)
