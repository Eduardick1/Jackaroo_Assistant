let meta = #{
    name: "jackaroo-build",
    description: "Build the Jackaroo overlay with subagents in one workspace, no worktree",
    when_to_use: "Build or continue the Android overlay from the area briefs. No worktrees.",
    phases: [
        #{ title: "Recall", detail: "mem-search, then the repo docs" },
        #{ title: "Contracts", detail: "Gradle skeleton and TrackerContracts" },
        #{ title: "Areas", detail: "deck, overlay, and vision in parallel" },
        #{ title: "Review", detail: "one reviewer per area" },
        #{ title: "Fix", detail: "apply Must fix notes only" },
        #{ title: "Integrate", detail: "one service locator" },
        #{ title: "Model lab", detail: "tiny rank classifier, not in the app" },
        #{ title: "Audit", detail: "scoped security review" },
        #{ title: "Verify", detail: "unit tests and assembleDebug" },
    ],
};

fn root_skills() {
    let s = "Workspace is C:/CODING/jackaroo_screen-catch. ";
    s += "Read these files before you change anything: AGENTS.md, GLOSSARY.md, .claude/napkin.md, docs/pipeline.md, ";
    s += ".grok/skills/android-overlay/SKILL.md, ";
    s += "C:/Users/EDUARD/.grok/skills/ponytail/SKILL.md, ";
    s += "C:/Users/EDUARD/.grok/skills/mem-search/SKILL.md. ";
    s += "Ponytail is full: the smallest change that meets the brief. ";
    s += "mem-search: search, then timeline, then the observations you still need. ";
    s += "If those tools are missing or empty, this repo is greenfield. Do not invent a past session. ";
    s += "No git worktree and no Orca worktree. Do not commit. Do not git init. ";
    s += "The shell is PowerShell 5.1. It has no &&. Gradle is .\\gradlew.bat. ";
    return s;
}

fn area_job(brief, owns, extra) {
    let s = root_skills();
    s += "Read ";
    s += brief;
    s += " and follow it. You may write only: ";
    s += owns;
    s += ". ";
    s += extra;
    s += " If the brief and a skill disagree, the brief and AGENTS.md win. ";
    s += "Use the glossary words. Do not add a dependency, a permission, or a class the brief does not name. ";
    return s;
}

phase("Recall");
let recall = agent(
    root_skills() + "Read-only. Run mem-search for Jackaroo deck, overlay, and vision. Then read AGENTS.md and docs/pipeline.md. Reply with one line: either the path of a prior decision that contradicts AGENTS.md, or the word greenfield. Do not edit files.",
    #{ label: "recall", capability_mode: "read-only" }
);
if recall == () || recall.success == false {
    log("recall did not answer; later agents still read the repo");
}

phase("Contracts");
let contracts = agent(
    area_job(
        "docs/agents/contracts.md",
        "the Gradle Kotlin DSL skeleton and model/TrackerContracts.kt",
        "Package is com.jackaroo.screencatch, module :app, as .grok/skills/android-overlay/SKILL.md says. Do not write DeckTrackerImpl, OverlayService, ScreenAnalyzerImpl, or a test of deck rules. "
    ),
    #{ label: "contracts", capability_mode: "read-write" }
);
if contracts == () || contracts.success == false {
    complete(#{ ok: false, summary: "contracts writer failed" });
}

let contracts_review = agent(
    root_skills() + "Read docs/agents/contracts.md and model/TrackerContracts.kt. Read C:/Users/EDUARD/.grok/skills/ponytail-review/SKILL.md and review only that diff. Write docs/reviews/contracts.md with the ponytail-review format. Do not edit Kotlin or Gradle. A missing Must fix means the file ends with Verdict: Ship.",
    #{ label: "review-contracts", capability_mode: "read-write" }
);
if contracts_review == () || contracts_review.success == false {
    complete(#{ ok: false, summary: "contracts review failed" });
}

let contracts_fix = agent(
    root_skills() + "Read docs/reviews/contracts.md. Apply a change only for a finding under Must fix, and only inside the Gradle skeleton or model/TrackerContracts.kt. If the review says Ship, or the file is missing, change nothing. Do not commit.",
    #{ label: "fix-contracts", capability_mode: "read-write" }
);
if contracts_fix == () || contracts_fix.success == false {
    complete(#{ ok: false, summary: "contracts fix failed" });
}

phase("Areas");
let area_results = parallel([
    #{
        label: "deck",
        capability_mode: "read-write",
        prompt: area_job(
            "docs/agents/deck-tracker.md",
            "domain/DeckTrackerImpl.kt and DeckTrackerTest.kt",
            "Also read .grok/skills/tracker/SKILL.md and docs/adr/0004-restart-deck-after-five.md. Run .\\gradlew.bat testDebugUnitTest when the skeleton exists. "
        ),
    },
    #{
        label: "overlay",
        capability_mode: "read-write",
        prompt: area_job(
            "docs/agents/overlay-ui.md",
            "ui/OverlayService.kt, MainActivity, and their layout resources",
            "Take IDeckTracker and IScreenAnalyzer from com.jackaroo.screencatch.AppGraph. Do not construct the implementations and do not create AppGraph. The integrate phase writes AppGraph. "
        ),
    },
    #{
        label: "vision",
        capability_mode: "read-write",
        prompt: area_job(
            "docs/agents/screen-analyzer.md",
            "vision/ScreenAnalyzerImpl.kt",
            "Also read docs/adr/0003-read-the-corner.md. The constructor takes IDeckTracker. Do not create AppGraph. Do not add a trained model. Do not call setRound, resetAll, or adjustCard. "
        ),
    },
]);

let area_i = 0;
for area_r in area_results {
    if area_r == () || area_r.success == false {
        complete(#{ ok: false, summary: "an area writer failed" });
    }
    area_i += 1;
}
log(area_i.to_string() + " area writers finished");

phase("Review");
let review_results = parallel([
    #{
        label: "review-deck",
        capability_mode: "read-write",
        prompt: root_skills() + "Read .grok/skills/tracker/SKILL.md, docs/agents/deck-tracker.md, and C:/Users/EDUARD/.grok/skills/ponytail-review/SKILL.md. Review domain/DeckTrackerImpl.kt and DeckTrackerTest.kt against that brief. Write docs/reviews/deck.md in the ponytail-review format. Do not edit Kotlin.",
    },
    #{
        label: "review-overlay",
        capability_mode: "read-write",
        prompt: root_skills() + "Read docs/agents/overlay-ui.md and C:/Users/EDUARD/.grok/skills/ponytail-review/SKILL.md. Review OverlayService, MainActivity, and their layouts against that brief. Write docs/reviews/overlay.md. Do not edit Kotlin or XML.",
    },
    #{
        label: "review-vision",
        capability_mode: "read-write",
        prompt: root_skills() + "Read docs/agents/screen-analyzer.md, docs/adr/0003-read-the-corner.md, and C:/Users/EDUARD/.grok/skills/ponytail-review/SKILL.md. Review vision/ScreenAnalyzerImpl.kt against that brief. Write docs/reviews/vision.md. Do not edit Kotlin.",
    },
]);

let review_i = 0;
for review_r in review_results {
    if review_r == () || review_r.success == false {
        complete(#{ ok: false, summary: "an area review failed" });
    }
    review_i += 1;
}
log(review_i.to_string() + " reviews written");

phase("Fix");
let area_fix = agent(
    root_skills() + "Read docs/reviews/deck.md, docs/reviews/overlay.md, and docs/reviews/vision.md. Also read .grok/skills/tracker/SKILL.md before a deck edit. Apply a change only for a finding under Must fix, and only in the file that finding names. A review that says Ship, or a missing review file, means you do not touch that area. Do not commit.",
    #{ label: "fix-areas", capability_mode: "read-write" }
);
if area_fix == () || area_fix.success == false {
    complete(#{ ok: false, summary: "area fix failed" });
}

phase("Integrate");
let wire = agent(
    root_skills() + "Read AGENTS.md. Create app/src/main/java/com/jackaroo/screencatch/AppGraph.kt only. It constructs DeckTrackerImpl and ScreenAnalyzerImpl and exposes them as the IDeckTracker and IScreenAnalyzer the overlay already calls. Do not rewrite the UI, the deck rules, or the vision parser. Add a manifest entry only when the overlay brief requires it and the overlay left it out. Do not commit.",
    #{ label: "integrate", capability_mode: "read-write" }
);
if wire == () || wire.success == false {
    complete(#{ ok: false, summary: "integrate failed" });
}

phase("Model lab");
let lab = agent(
    root_skills() + "Read .grok/skills/on-device-rank/SKILL.md and docs/adr/0003-read-the-corner.md. Write only model-lab/README.md and model-lab/train.py. train.py must exit without training when model-lab/crops/ has no images. Do not edit anything under app/. Do not download weights. Do not start a long training job. Do not commit.",
    #{ label: "model-lab", capability_mode: "read-write" }
);
if lab == () || lab.success == false {
    complete(#{ ok: false, summary: "model lab failed" });
}

phase("Audit");
let audit = agent(
    root_skills() + "Read .grok/skills/cloudflare-audit/SKILL.md and then C:/Users/EDUARD/.grok/skills/security-audit/SKILL.md. Guidance mode only. Review the manifest, MediaProjection start path, overlay window, and SharedPreferences. Write docs/reviews/security.md. Do not edit the app. Do not start a six-phase audit. Do not spawn more agents. Do not open a URL or a device.",
    #{ label: "audit", capability_mode: "read-write" }
);
if audit == () || audit.success == false {
    complete(#{ ok: false, summary: "audit failed" });
}

phase("Verify");
let checks = agent(
    root_skills() + "From the repo root run .\\gradlew.bat testDebugUnitTest and then .\\gradlew.bat assembleDebug. Do not edit files. Reply with the two exit codes and the first failing test name if one failed.",
    #{ label: "verify", capability_mode: "execute" }
);
if checks == () || checks.success == false {
    complete(#{ ok: false, summary: "gradle failed" });
}

complete(#{
    ok: true,
    summary: "overlay pipeline finished",
    reviews: "docs/reviews/",
    model_lab: "model-lab/",
});
