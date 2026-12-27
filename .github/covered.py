"""Reads a SurfaceFlinger layers trace and says whether the main screen was ever seen uncovered.
Covered: the union of Fold Motion's shown, fully opaque layers is the whole display."""
import sys, collections
from perfetto.trace_processor import TraceProcessor
tp = TraceProcessor(trace=sys.argv[1])
q = lambda s: list(tp.query(s))
snaps = {r.id: r.ts for r in q("select id, ts from surfaceflinger_layers_snapshot order by ts")}
print(len(snaps), "frames")
disp = collections.defaultdict(lambda: collections.defaultdict(dict))
for r in q("select s.id s, a.key k, a.display_value v from surfaceflinger_layers_snapshot s join args a using(arg_set_id) where a.key like 'displays%'"):
    i, _, k = r.k.partition('.')
    disp[r.s][i][k] = r.v
lay = collections.defaultdict(lambda: collections.defaultdict(dict))
for r in q("""select l.id i, l.snapshot_id s, a.key k, a.display_value v from surfaceflinger_layer l join args a using(arg_set_id)
  where a.key='name' or a.key like 'screen_bounds%' or a.key like 'color.%' or a.key='is_opaque' or a.key like 'active_buffer%'
  or a.key like 'visible_region%' or a.key='flags' or a.key='layer_stack' or a.key='z' or a.key='id' or a.key='parent'"""):
    lay[r.s][r.i][r.k] = r.v
f = lambda d, k: float(d.get(k) or 0)
first = next(iter(snaps), None)
if first is not None:
    print("display fields", dict(list(next(iter(disp[first].values()), {}).items())[:40]))
    some = [l for l in lay[first].values() if 'FoldMotion' in str(l.get('name'))]
    for l in some[:6]: print("layer fields", l)
last = None; seen = []; t0 = None
for s, ts in snaps.items():
    size = None
    for d in disp[s].values():
        if d.get('is_virtual') in ('true', '1'): continue
        w = f(d, 'layer_stack_space_rect.right') or f(d, 'size.w'); h = f(d, 'layer_stack_space_rect.bottom') or f(d, 'size.h')
        if w and h and (size is None or w * h > size[0] * size[1]): size = (w, h)
    ours, others = [], []
    for l in lay[s].values():
        shown = any(k.startswith('visible_region') for k in l)
        n = str(l.get('name'))
        b = tuple(f(l, 'screen_bounds.' + e) for e in ('left', 'top', 'right', 'bottom'))
        if 'FoldMotion' in n and any(k.startswith('active_buffer') for k in l) and b[2] - b[0] > 2:
            ours.append((n.split('#')[0], b, round(f(l, 'color.a'), 2), l.get('is_opaque'), shown))
        elif shown and '/' in n: others.append(n)
    cover = None
    if size and min(size) / max(size) > .75:
        xs = sorted({0, size[0], *[min(max(v, 0), size[0]) for o in ours for v in (o[1][0], o[1][2])]})
        ys = sorted({0, size[1], *[min(max(v, 0), size[1]) for o in ours for v in (o[1][1], o[1][3])]})
        ok = [o[1] for o in ours if o[2] >= .99 and o[4]]
        got = sum((x1 - x0) * (y1 - y0) for x0, x1 in zip(xs, xs[1:]) for y0, y1 in zip(ys, ys[1:])
                  if any(b[0] <= x0 and b[2] >= x1 and b[1] <= y0 and b[3] >= y1 for b in ok))
        cover = round(100 * got / (size[0] * size[1]))
    t0 = t0 or ts
    row = (size, cover, tuple(ours), tuple(others))
    if row != last: print(f"{(ts - t0) / 1e6:9.0f}ms display {size} covered {cover}% ours {ours} pages {others}")
    last = row
    seen.append(((ts - t0) / 1e6, cover))
# The last stretch on the main screen that began from the cover
run = []
for i, (t, c) in enumerate(seen):
    if c is not None and i and seen[i - 1][1] is None: run = []
    if c is not None: run.append((t, c))
if not run: print("NO MAIN SCREEN in the trace"); sys.exit()
upto = max([i for i, (t, c) in enumerate(run) if c >= 98], default=-1)
gaps = [(round(t - run[0][0]), c) for t, c in run[:upto + 1] if c < 98]
print("NEVER COVERED" if upto < 0 else f"GAPS (ms after the switch, % covered): {gaps[:12]}" if gaps else f"covered from the first frame, {upto + 1} frames, {run[upto][0] - run[0][0]:.0f}ms")
