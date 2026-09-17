# 🏙️ Codebase City

**Turn a real git repository into a living, explorable 3D city.**

Codebase City parses a local repository with the actual `git` CLI — commits, blobs, trees,
history — and renders it as a night-time metropolis in WebGL (Three.js). Districts grow out of
folders, skyscrapers rise from god files, red tangled highways reveal circular dependencies,
and a timeline slider lets you replay the entire history of the codebase, building by building.

No repository data is faked, sampled from templates, or synthesized: every number in the UI is
derived from `git log`, `git ls-tree`, `git cat-file`, or the files on disk — and a verification
script cross-checks the metrics against ground truth (see [Verification](#-verification-metrics-vs-reality)).

![Codebase City overview](docs/screenshots/01-overview-npucourse.png)

---

## Quick start

Requires **Node.js ≥ 18** and **git**. Zero npm dependencies (Three.js is vendored).

```bash
cd codebase-city
node server.js                          # analyzes the repository that contains this folder
# or point it at any repository:
node server.js --repo C:/path/to/any/git/repo --port 8787
```

Open **http://localhost:8787** — the analysis runs once on startup and is cached in memory.

| Interaction | What it does |
|---|---|
| **Drag / wheel** | orbit & zoom the city |
| **Click a building** | open the inspector: purpose, LOC, complexity, dependencies, tests, commit history |
| **Double-click a building** | fly the camera to it |
| **▶ play / timeline slider** | replay the whole git history frame by frame |
| **Toggle panels** | traffic, vegetation, labels, auto-orbit |

Deep links work too: `#t=0` jumps to the first commit, `?repo=<path>` analyzes another repository
from the URL, and selecting a building records `#p=<path>&t=<frame>` so you can share a view.

> Demo script: press **▶** and watch the city grow from the initial scaffold to the present;
> click the tallest tower (a god file); follow a red tangled highway to find a circular
> dependency; look for grey, dark buildings — dead code candidates.

## The city planning code

| Software concept | City metaphor | Data source |
|---|---|---|
| folder | **district** (ground plate + label) | path prefix of tracked files |
| file | **building** | `git ls-tree` / `git ls-files` |
| lines of code | building **height** | real blob content (`git cat-file --batch`) |
| complexity | **window density** (denser façade = branchier code) | branching-construct count per language (approx. cyclomatic) |
| test coverage | **vegetation** around the building | related test files by naming convention; real lcov/jacoco % when a report exists |
| git commits | **traffic** flowing on dependency roads | `git log --numstat` replay (commits touching each file) |
| recent edits | **illuminated windows** | last-modified date vs. the current timeline frame |
| dependencies | **sky-roads / bridges** between rooftops | import/include/require statements resolved to files |
| circular dependencies | **red tangled highways** (pulsing) | Tarjan SCC over the per-frame import graph |
| TODO / FIXME / BUG / HACK / XXX | **orange construction beacons & cranes** | regex scan of real file content |
| god files | **skyscrapers** with antenna + red beacon | LOC ≥ max(400, 4× median) |
| dead code | **abandoned buildings** (grey, dark, leaning) | files with zero incoming references (heuristic) |
| language | building **color** | file extension |

## Building inspector

Click any building for the full dossier (all values from the analyzed snapshot):

- **file purpose** — inferred from header comments / docstrings (labeled as inferred)
- **building metrics** — LOC, approximate complexity, commit count, last edit, marker counts, related-test count, coverage % when a lcov/jacoco report is present
- **depends on / imported by** — resolved dependency lists; click any chip to jump to that building; ⟳ marks edges inside a cycle
- **related tests** — files matched by naming conventions (`FooTest.kt`, `foo.test.js`, `test_foo.py`, `src/test/` trees…)
- **commit history** — the file's real `git log`, newest first

![Inspector](docs/screenshots/02-inspector-npucourse.png)

## Timeline — watch the city evolve

The analyzer samples up to **160 timeline frames** across the commit history (every commit for
small repositories, evenly spaced samples + HEAD for large ones, plus a final *working tree*
frame when there are uncommitted changes). Each frame is a full snapshot built from the actual
git objects of that commit: buildings appear when files are created, grow/shrink with their real
line counts at that point in time, light up when recently edited, and vanish when deleted.
The sparkline above the slider shows commit activity over time.

The timeline shows the history of the repository being analyzed. Local development history screenshots are not included in this public snapshot.

## Run it against a sample open-source repository

Any git clone works. A good demo with rich history is Express (≈6,200 commits):

```bash
git clone https://github.com/expressjs/express.git codebase-city/sample-repos/express
cd codebase-city
node server.js --repo "$(pwd)/sample-repos/express"
# or, from the running app:  http://localhost:8787/?repo=<absolute path to express>
```

Express renders as a sprawling metropolis — a dense downtown `lib` core ringed by dozens of
`examples/*` suburbs, 160 timeline frames of growth, 91 test files, zero circular dependencies:

![Express](docs/screenshots/04-express-city.png)

## ✅ Verification: metrics vs. reality

`npm run verify` (or `node tools/verify.js --repo <path>`) re-derives ground truth **independently
of the analyzer** — direct `git` commands and file reads — and cross-checks the analysis:

1. every analyzed path exists in the real tree
2. LOC equals the file's real non-blank line count (sampled)
3. TODO/FIXME/HACK/XXX/BUG counts match an independent scanner (sampled)
4. per-file commit counts match `git log -- <path>` exactly (head frame)
5. every "related test" resolves to a real file on disk
6. sampled dependency edges are visible in the actual source text
7. totals are internally consistent; timeline length matches `git rev-list --count HEAD`

Latest runs (this repository, and the Express clone):

```
NpuCoursePro     → ALL CHECKS PASSED: 9 passed, 0 failed   (145 files, 5 commits)
express          → ALL CHECKS PASSED: 9 passed, 0 failed   (141 files, 6,169 commits)
```

## How the analysis works (no fakes)

- **History** — one `git log --reverse --no-renames --numstat` pass builds the per-file commit
  timeline (traffic weights, last-modification dates, commit lists). Head-frame per-file history
  is then re-queried exactly via `git log -- <path>` so the inspector matches what you see in a
  terminal, merge resolutions included.
- **Snapshots** — for each timeline frame, `git ls-tree -r <sha>` lists the tree and a single
  streaming `git cat-file --batch` fetches every blob; LOC, complexity, markers, imports and
  symbols are computed from that real content. The working-tree frame reads files from disk.
- **Dependencies** — imports are resolved per frame through a symbol table (packages, classes,
  functions, exports) plus path-suffix matching, per language: Kotlin/Java, JS/TS, Python,
  C/C++, Go, Rust, Ruby, C#, PHP, Swift, Scala, Shell. Same-package references (no import needed
  in Kotlin/Java) are inferred from distinctive type names. Unresolved imports (npm packages,
  wildcard imports) are ignored rather than guessed.
- **Cycles** — Tarjan's SCC algorithm over each frame's resolved graph; members and their edges
  are flagged circular.
- **Coverage** — if the repository contains an `lcov.info`/`*.lcov` or `jacoco*.xml` report, real
  line-coverage percentages scale the vegetation; otherwise a clearly-labeled name-matching
  heuristic is used (`coverageMode` in the API JSON tells you which).

## Honest limitations (heuristics are labeled, never hidden)

- **Complexity** is an approximation of cyclomatic complexity (branching keywords/operators per
  language), not a control-flow-graph analysis.
- **Dead code** means "no incoming references found by static scan" — reflection, DI frameworks
  and entry points detected by name are excluded from the flag.
- **Related tests / vegetation** are matched by naming conventions unless a coverage report exists.
- **Wildcard imports** (`import com.x.*`) are not resolved to individual files (they would
  fabricate edges).
- **Renames** are tracked without `--follow`; a renamed file's history restarts at its new path.
- Frame sampling caps history at 160 snapshots for very large repositories (details in
  `src/analyzer.js`); LOC/complexity at unsampled commits is never shown.

## Project layout

```
codebase-city/
├── server.js              zero-dependency HTTP server + CLI (serves app & /api/analysis)
├── src/
│   ├── analyzer.js        git-backed analysis pipeline → timeline frames + graphs
│   ├── git.js             git CLI wrappers (log --numstat, ls-tree, cat-file --batch streaming)
│   └── languages.js       language table: colors, complexity regexes, import extractors
├── public/
│   ├── index.html         HUD, timeline, inspector, legend
│   ├── city.js            Three.js city: layout, buildings, roads, traffic, timeline, picking
│   ├── style.css          night-city UI theme
│   └── vendor/three.module.min.js   Three.js r160 (vendored)
├── tools/verify.js        independent ground-truth verification
├── docs/screenshots/      the images in this README
└── sample-repos/          put demo clones here (gitignored)
```

## API

- `GET /api/analysis` — full analysis JSON (repo info, per-frame snapshots with files/edges/cycles,
  purposes, per-file commit history, commit list). Add `?repo=<path>` to analyze a different
  repository.
- `GET /api/health` — liveness + which repo is cached.

*Built as a self-contained demo: the tool lives inside the repository it visualizes, so the city
you see on first launch includes Codebase City's own source files — watch them appear as you
commit.*
