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
