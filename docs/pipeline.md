# Build pipeline

Executable workflow: `.grok/workflows/jackaroo-build.rhai`

Run it with `/workflow jackaroo-build`. Agents share this workspace. Nobody creates a worktree. A later phase starts only after the phase before it finishes. Inside a phase, agents that own different files run together.

| Phase | Agents | Writes |
| --- | --- | --- |
| Recall | 1 read-only | nothing |
| Contracts | writer, then reviewer | Gradle skeleton, `model/TrackerContracts.kt` |
| Areas | deck, overlay, vision | the files in each area brief |
| Review | one reviewer per area | `docs/reviews/*.md` |
| Fix | 1, only when a review says Must fix | the owned files named in that review |
| Integrate | 1 | `app/src/main/java/com/jackaroo/screencatch/AppGraph.kt` |
| Model lab | 1 | `model-lab/` only |
| Audit | 1 read-only | `docs/reviews/security.md` |
| Verify | 1 | nothing, runs the two Gradle tasks |

Every agent inherits this session's model. A pin of Codex `gpt-6.1-sol` at `xhigh` was refused: this catalog does not allow an explicit subagent model.

Skills each agent is told to read:

- `ponytail` and `mem-search` on every agent
- `android-overlay` on every agent that writes the app
- `tracker` on the deck writer and the deck reviewer
- `on-device-rank` on the model-lab agent
- `cloudflare-audit` on the audit agent, which then follows the installed security-audit skill in guidance mode

The model lab does not replace ML Kit. `docs/adr/0003-read-the-corner.md` still keeps a trained model out of the app until a phone test fails.

Do not commit from this pipeline.
