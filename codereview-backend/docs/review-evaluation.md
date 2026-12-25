# Review evaluation and verification

## Result status

The baseline and updated Groq figures in this document are historical results from a small synthetic corpus. The updated run's 88.9% F1 is conditional on accepting a SQL finding at either line 9 or line 10; the line-10 alternative cannot be shown to have been fixed before that run. It is a retrospective sensitivity analysis, not a score for the final prompt and context implementation or a production accuracy claim.

The final live evaluation did not complete. Its only request attempt timed out without a provider response, usage data, or rate-limit headers. No final findings or final accuracy metrics are available. The current prompt and context changes therefore remain unverified against Groq.

## Corpus and scoring rules

The synthetic Java and Markdown corpus has 13 labeled fixtures: 3 tuning, 3 held-out, and 7 regression-only. Six fixtures (the tuning and held-out cases) are the paired live Groq sample. Fixtures are not executed and contain no real credentials. Clean fixtures have explicit rationales. Regression-only and ambiguous cases are not included in aggregate detection metrics.

The SQL injection is one expression spanning the `executeQuery` call and its concatenated argument at lines 9–10. Both lines are defensible locations for that one defect: the sink is at line 9 and the unsafe concatenation is at line 10. The current manifest accepts both locations. Its last-write time is after the historical updated result, and local file metadata cannot show which fields changed. The line-10 alternative therefore cannot be proven to have been predeclared. Metrics that accept line 10 are retrospective; strict line-9 sensitivity results are included. The labels were not changed during the final evaluation attempt.

For aggregate metrics, a true positive is a unique expected defect reported at an accepted file and line. A wrong-line report is a false positive and leaves the expected defect as a false negative. Repeated reports of the same underlying defect are counted separately as duplicates and excluded from TP/FP so duplicates cannot inflate recall or distort precision. Duplicate rate is extra duplicate reports after the first divided by all raw finding reports in that evaluator output. Precision is TP/(TP+FP), recall is TP/(TP+FN), and F1 is 2TP/(2TP+FP+FN). A zero denominator is reported as N/A; when there are expected defects but no predictions, precision is N/A, recall is 0, and F1 is 0. Severity agreement means the reported severity falls in the label's accepted range. Location rate is expected defects reported at an accepted location divided by all expected defects. Actionability means a true-positive finding includes a practical correction supported by its fixture label; this is a coarse fixture-based assessment, not a user-utility measure. Clean false positives are counted per unsupported defect on the two clean live fixtures.

## Historical baseline live evaluation

The existing review engine sends the changed patch to Groq but not the already available source context. Its response uses JSON object mode and locally validates fields, paths, and source line bounds. Finding merging requires path, line, title, and description to match after whitespace/case normalization. Consequently, differently worded Semgrep and AI reports for one defect remain separate. Scoring is deterministic and unchanged in this evaluation.

The six-case baseline ran with `openai/gpt-oss-120b`. All six calls succeeded, with no parse failures or retries. The cumulative reported usage was 2,109 prompt tokens and 1,760 completion tokens; cumulative latency was 21,646 ms (3,608 ms mean, 1,910 ms median). Groq response headers reported a limit of 100 requests/day and 8,000 tokens/minute; after the six calls, 94 requests and 7,265 tokens remained. Exact billing or payment-method status was not available from the API response.

| Evaluator | TP | FP | FN | Precision | Recall | F1 | Duplicates | Duplicate rate | Clean false positives |
| --- | ---: | ---: | ---: | ---: | ---: | ---: | ---: | ---: | ---: |
| Groq only | 3 | 2 | 1 | 60.0% | 75.0% | 66.7% | 1/6 | 16.7% | 0 |
| Semgrep `p/default` | 1 | 0 | 3 | 100.0% | 25.0% | 40.0% | 0/1 | 0.0% | 0 |
| Combined baseline, unique defects | 3 | 2 | 1 | 60.0% | 75.0% | 66.7% | 2/7 | 28.6% | 0 |

The combined baseline emitted seven reports for five unique underlying issues, including two duplicate reports. Semgrep and Groq both reported the SQL injection at `SqlLookup.java:9` with different wording. Groq also reported both missing authorization and an unused `currentUser` parameter at `ReportService.java:9`; these describe the same missing ownership check in this fixture. The baseline exact-text merge retained both reports from each pair because their wording differed.

### Split results

These rows use the current line-9/line-10 SQL location judgment. Groq split results are live outputs; combined rows are deterministic replay of the recorded Groq findings with the recorded Semgrep result.

| Split and evaluator | TP / FP / FN | Precision | Recall | F1 | Duplicates / raw reports |
| --- | ---: | ---: | ---: | ---: | ---: |
| Tuning, Groq baseline | 1 / 2 / 1 | 33.3% | 50.0% | 40.0% | 0 / 3 |
| Tuning, Groq updated live | 2 / 1 / 0 | 66.7% | 100.0% | 80.0% | 0 / 3 |
| Held-out, Groq baseline | 2 / 0 / 0 | 100.0% | 100.0% | 100.0% | 1 / 3 |
| Held-out, Groq updated live | 2 / 0 / 0 | 100.0% | 100.0% | 100.0% | 0 / 2 |
| Tuning, combined baseline | 1 / 2 / 1 | 33.3% | 50.0% | 40.0% | 1 / 4 |
| Tuning, combined updated replay | 2 / 1 / 0 | 66.7% | 100.0% | 80.0% | 1 / 4 |
| Held-out, combined baseline | 2 / 0 / 0 | 100.0% | 100.0% | 100.0% | 1 / 3 |
| Held-out, combined updated replay | 2 / 0 / 0 | 100.0% | 100.0% | 100.0% | 0 / 2 |

Semgrep alone reported one tuning true positive and no held-out findings: tuning 1/0/1 (precision 100%, recall 50%, F1 66.7%), held-out 0/0/2 (precision N/A, recall 0%, F1 0%), and pooled 1/0/3 (100%, 25%, 40%). Both clean fixtures had zero findings from Groq in both live stages; Semgrep also had zero findings on them.

Baseline location rate was 3/4 (75.0%): SQL injection, boundary error, and ownership check were on accepted lines; the resource leak was misplaced. Severity agreement was 3/3 (100%) for correctly located true positives. Actionability was 3/3 (100%) for those true positives because each supplied a fixture-supported correction. The two incorrect findings were the resource leak at the wrong line and the unsupported `ResultSet` warning.

Groq correctly reported SQL injection, the off-by-one access, and the missing ownership check at their accepted lines. It reported the resource leak at the method signature instead of the stream-opening line, so that report was a false positive and the expected resource leak was a false negative. It also incorrectly said a `ResultSet` was not closed even though the enclosing try-with-resources closes its `Statement`. JDBC specifies that closing a `Statement` closes its current `ResultSet` ([Java SE `Statement.close`](https://docs.oracle.com/en/java/javase/21/docs/api/java.sql/java/sql/Statement.html#close())). Neither clean fixture received a finding. All three correctly located baseline findings had an accepted severity and a fixture-supported correction. The single Semgrep finding was the correctly located SQL injection.

Semgrep ran over all 13 fixtures using the project's `p/default` configuration and reported only the labeled SQL injection. These small synthetic results are diagnostic evidence for this corpus, not a production accuracy estimate.

## Historical updated live evaluation

The paired updated live run used the same six fixtures and unchanged labels. All six calls succeeded with no parse failures or retries. Groq reported 5,255 prompt tokens and 2,153 completion tokens, with 7,390 ms cumulative latency (1,232 ms mean, 1,259 ms median). The response header still reported a 100-request/day and 8,000-token/minute limit; after the updated stage, 89 requests and 5,418 tokens remained. The persisted local request ledger counted 12 HTTP attempts across both stages. The account-level remaining-request header decreased by five between stage snapshots, so it did not reconcile one-for-one with the local six-call count; the provider's dashboard remains the authoritative usage record.

| Evaluator | TP | FP | FN | Precision | Recall | F1 | Duplicates | Duplicate rate | Clean false positives |
| --- | ---: | ---: | ---: | ---: | ---: | ---: | ---: | ---: | ---: |
| Groq only, baseline | 3 | 2 | 1 | 60.0% | 75.0% | 66.7% | 1/6 | 16.7% | 0 |
| Historical Groq updated live output, retrospective line acceptance | 4 | 1 | 0 | 80.0% | 100.0% | 88.9% | 0/5 | 0.0% | 0 |
| Combined baseline engine | 3 | 2 | 1 | 60.0% | 75.0% | 66.7% | 2/7 | 28.6% | 0 |
| Combined updated output replayed through the final engine | 4 | 1 | 0 | 80.0% | 100.0% | 88.9% | 1/6 | 16.7% | 0 |

The updated model reported the SQL injection, resource leak, boundary error, and missing ownership check at accepted lines and severities. It stopped producing the separate unused-parameter report. It still emitted an unsupported `ResultSet not closed` report for the SQL fixture; the owning `Statement` is in try-with-resources, so that result set is closed with it. The two clean fixtures remained empty. All four expected findings include a practical correction. No malformed response or unsupported file path was returned.

Updated location rate was 4/4 (100%), severity agreement was 4/4 (100%), and actionability was 4/4 (100%) under the fixture-based correction criterion. The remaining unsupported `ResultSet` report was the only false positive. The combined replay retained that one false positive while reducing duplicate reports from two of seven to one of six.

The actual Semgrep result at `SqlLookup.java:9` and the updated Groq result at line 10 describe the same formatted SQL vulnerability. The independent review found that matching solely by SQL family and a one-line distance could also merge distinct SQL defects. The final engine therefore consolidates only normalized exact matches; it preserves differently worded same-line and adjacent-line reports when the result contract does not carry enough statement identity to establish that they are the same issue. Replaying the six updated Groq results plus the observed Semgrep result through that engine yields six reports for five underlying issues: four true positives, one `ResultSet` false positive, and one duplicate SQL-injection report.

Under the retrospective line-9/line-10 location judgment, the historical updated Groq output computes to 80.0% precision, 100.0% recall, and 88.9% F1 on this six-case sample. These figures do not measure the final implementation. If only line 9 is accepted, the updated SQL report at line 10 becomes one false positive and the SQL defect becomes a false negative. The historical updated output then computes to 60.0% precision, 75.0% recall, and 66.7% F1—the same pooled result as baseline. Because the line-10 alternative cannot be proven to predate the updated run, the apparent improvement is not conclusive.

Deterministic replay of the historical updated output through the current engine has the same defect-level TP/FP/FN metrics as the Groq-only updated row, with one extra duplicate SQL report across Semgrep and Groq. The engine does not consolidate this differently worded pair because it cannot prove the two line locations are the same SQL expression. This avoids merging distinct defects at the cost of retaining a possible duplicate publication comment.

Reported token usage increased from 3,869 to 7,408 across the two historical six-call stages. After those runs, context selection was tightened to omit source lines already present in the diff; Semgrep findings were scoped to ranges that intersect added lines. On the synthetic `SqlLookup.java` fixture, local reconstruction of the user-content JSON is 1,426 characters with duplicated source context and 662 characters with the final selection (764 fewer, 53.6%). The harness saved responses and usage, not request bodies, so the first body size is reconstructed rather than captured. This is a character-count comparison, not measured token savings. The final controlled request attempt timed out before returning a response, so these refinements have not been successfully evaluated live.

The current prompt tells Groq that surrounding context is sampled and incomplete, and states the JDBC `Statement`/`ResultSet` ownership rule. These are general review constraints rather than fixture-specific filters. Their effect is unverified because the final request attempt timed out.

## Final live evaluation status

One final request attempt was made using the frozen six-fixture evaluation and the configured `openai/gpt-oss-120b` model. It timed out before a response arrived. The provider returned no findings, token usage, or rate-limit headers. No retry or subsequent request was sent. The cumulative local request ledger retains 13 attempts: 12 from the historical baseline and updated stages plus this final attempt. Its final-stage counter is one and current remaining quota is marked unknown. Whether Groq received or charged the timed-out attempt is unknown.

There are no final evaluation predictions to compare with the labels. Final TP, FP, FN, precision, recall, F1, latency, and token usage are unavailable. Historical baseline and updated results above remain historical and must not be presented as accuracy results for the current prompt and context implementation.

## Deterministic verification

The complete Maven verification passed with live evaluation disabled: 164 tests run, zero failures, zero errors, and 17 skipped. The skipped tests were the opt-in live Groq test and the 16 opt-in PostgreSQL tests. The PostgreSQL suite was then run separately against a disposable PostgreSQL 16 container with Hibernate schema update enabled: 16 passed, zero failures, zero errors, and zero skipped. Review engine and synthetic corpus tests passed in the Maven run. These deterministic results verify code paths and database behavior; they do not establish live model accuracy.

Added-line filtering can miss a Semgrep finding whose unchanged line became unsafe because a nearby check was deleted. The service intentionally does not retain every finding in a deletion hunk: it cannot establish that an unchanged finding was caused by the deletion, and doing so would reintroduce unrelated pre-existing findings. Source larger than the retrieval limit can be unavailable to Semgrep, and binary files with no textual patch are not analyzed by either reviewer. Those cases can produce a partial-coverage warning. If GitHub omits or truncates a patch while reporting nonzero additions or deletions, extraction fails instead of returning a partial review. Scores are finding-based and unchanged, so a review with partial coverage can still show 100; the appended warning makes that limitation visible. These warnings do not mean that a review covers every changed behavior.

The historical updated output also contained an unsupported `ResultSet` leak warning. The current prompt states the JDBC `Statement`/`ResultSet` ownership rule, but the final live request timed out, so its effect is not known. Differently worded findings for the same defect can remain separate because deduplication requires normalized exact text and location.

Historical model response headers matched the configured free-plan request and token limits. The user confirmed the configured key belongs to the free-plan organization and that paid Developer billing is inactive. Current remaining quota was not available after the timeout. No paid feature was enabled.
