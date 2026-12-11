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
