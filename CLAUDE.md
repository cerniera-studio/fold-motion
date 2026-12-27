# Main is the build

This repo belongs to Mechack's cerniera-studio portfolio. Every chat working here follows this rule. The full version, with its history, is the project doc `claude/main-is-the-build.md`.

**Why:** branch builds publish pre-releases that Officina installs, so a change can look finished on the phone while main never gets it. The next change is then branched from main, and the approved work is lost (Nastro, 24 and 29 Nov 2026; Fold Widgets, 29 Nov 2026).

## Before you start

1. **Start from the latest main.** `git fetch`, then branch from `origin/main`. Never branch from another feature branch or a stale checkout.
2. **Check for stranded work.** List the branches and open PRs. If any branch has commits not in main (`git rev-list --count origin/main..origin/<branch>` > 0), stop and tell Mechack before building on top. Leave out `screens*`, `gh-pages` and the "replaced" list in the project doc. If another chat has an open PR, review that PR instead of rebuilding the work.

## Finishing

3. **Not done until it's on main.** When Mechack approves a change, merge it into main in the same session. Confirm with `git merge-base --is-ancestor <branch> origin/main`, and check that main's build is green.
4. **Name the build he installs.** End every piece of work with main's commit and its **Build APK** number, the one Officina shows (e.g. "main f809d8c, Build APK 142"). Never give another workflow's run number (Shapes test, launch, Kit build): those count separately and install nothing.
5. **Never say finished while work sits on a branch.**
6. **Clear up.** Once a branch is merged, ask Mechack to delete it on GitHub (Branches page, bin icon), because Claude's sessions can't delete branches. If he rejects a branch's work, ask him to delete it too.

**Apps using the Kit:** merge the Kit change into Kit main first, then repin the app's `kit` submodule to Kit main before merging the app.

# Premium detail: never settle (11 Dec 2026)

Mechack's standing rule for every app, feature and enhancement. The full version is the project doc `claude/premium-detail.md`; read it before any design or visual work in this repo.

- **Always, not on request.** Strive for the best possible result in every piece of work, large or small. Don't wait to be asked to "push the boundaries".
- **Never settle.** "Good enough", "average" or "it works" is not a finishing point. Stop when the work is the best it can be.
- **Keep improving.** Each review raises the bar again; bring ideas he hasn't asked for when they make the work better.
- **Push what's possible.** Aim for what hasn't been done on a phone yet, not just what other apps do. Find the way through a hard problem before deciding it can't be done.
- **The reference is Nastro's thirty-first review:** real materials drawn as themselves (suede, spun copper, polished bevels, brass), one clean outline with openings cut into the material, every detail doing a job, parts at the real object's scale and logic, designed empty states, type set as a maker would (Italiana, champagne #D9BB86, tracked capitals). The bar keeps rising.
- Every detail still serves a function (Bellezza Necessaria), stays legible, and holds up in every shape and orientation (claude/adaptive-quality.md).

# The design mandate (27 Dec 2026)

Mechack's standing rule for how every app and feature looks and feels. The full mandate, ready to paste, is the project doc `claude/mandate-to-paste.md`; the doctrine behind it is `claude/bellezza-necessaria.md`. Read them before any design or visual work in this repo.

- **Bellezza Necessaria:** every element answers "which force or need put this here?", or it is left out. Membrane (one continuous surface that yields), Concentrato (the faster the gesture, the emptier the screen), Giulietta (controls hidden until the hand reaches for them).
- **Deconstructivism: break the grid with intent.** Question the expected layout. Use asymmetry, offset, angled planes and layered fragments where they create energy or direct the eye; treat empty space as a designed shape; let seams, joints and the hinge show. Controlled, never chaotic: the fragments still belong to one membrane, and reading order, legibility and the place of a control are never fractured.
- **Fitts's Law: easy to reach.** The most used actions are the largest and nearest the thumb or the last touch. Touch targets are at least 48 dp, even when the drawn mark is smaller or hidden in the trim. Related actions sit together; destructive ones sit apart. Check reach one-handed on the cover screen and two-handed on the main screen.
- **The seven pillars.** Every app and feature is useful, usable, findable, credible, accessible, desirable and valuable.
- **When principles pull apart,** look for a way to fuse them first. If none works, usability, accessibility and reach come before visual effect.

# Build what was asked: the brief check (13 Dec 2026)

Mechack's standing rule for every repo and session. The full version is the project doc `claude/brief-check.md`. *Why:* Soglia (13 Dec) was asked for across Fold Motion but was quietly narrowed to Travaso, behind a setting that wasn't on by default, and reported done. He saw no change, and the work was wasted.

1. **Start from his words.** Quote his exact request (chat, daily page reply or the card he approved) at the top of the design doc.
2. **Mismatch or ambiguity: stop and ask.** If the request names something that doesn't exist or doesn't match the code, or can be read more than one way (which styles, screens or apps; on by default or opt-in), ask him in one or two plain lines before writing code. Never narrow, widen or reinterpret the scope silently.
3. **Visible by default.** What he asked for is on and visible once he installs the build, unless he said otherwise. If it needs a setting, permission or another app, ask before building.
4. **Re-check before merging.** Whoever merges compares his exact words with what the code does, including work written by another session. Raise any difference with him first.
5. **Say what he'll see.** Every "done" names what he will see and where, alongside main's commit and Build APK number.
