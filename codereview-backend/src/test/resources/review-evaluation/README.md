# Synthetic review evaluation corpus

These fixtures are synthetic Java or Markdown snippets. They are not executed and contain no real credentials or repository code. `manifest.json` defines expected defects before evaluation and separates tuning cases from held-out cases. Regression-only cases exercise safety and reconciliation behavior but are excluded from aggregate detection metrics.

`liveEvaluation` marks the six small fixtures selected for any explicitly enabled Groq comparison. Normal Maven verification must not make provider requests. The line numbers in each expected defect point to the relevant source line in the fixture.

Some findings can share a source line. The `same-line-two-defects` case deliberately contains a SQL injection and a synthetic credential disclosure on one line; matching only by path and line would merge distinct defects.

Expected results are engineering labels, not a claim that Semgrep or an AI model can detect every issue. Cases requiring business or deployment context are marked ambiguous and are not scored as definite defects.

The SQL fixture's alternative line 10 acceptance is retrospective: its presence in the current manifest cannot be shown to predate the historical updated Groq run. Metrics that accept that location are conditional and are not a final implementation accuracy result. See [`review-evaluation.md`](../../../../docs/review-evaluation.md) for the evaluation history and current verification status.
