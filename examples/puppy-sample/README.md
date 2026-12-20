# TestThisPuppy sample cart app

This disposable Node.js example needs no install, no database, and no external service. Both folders have identical tests. The buggy copy has exactly one intentional arithmetic difference: it ignores quantity when calculating a line subtotal.

In the local TestThisPuppy workbench, use these settings:

1. Pick **Project folder** and enter one of the two paths below.
2. Pick **Node.js** and select **Language module** plus **Project tests**.
3. Set **Repeat** to **1** for the simplest first run (the report makes each repetition explicit if you increase it).
4. Check the box to trust this local sample project, then run the checks.

| Folder | Node.test outcome | Workbench outcome |
| --- | --- | --- |
| `C:\projects\testthispuppy\examples\puppy-sample\buggy-app` | 4 pass, 1 fail | Syntax passes; the project-tests check fails. |
| `C:\projects\testthispuppy\examples\puppy-sample\passing-app` | 5 pass, 0 fail | Syntax and project-tests checks both pass. |

To drive the red-to-green demonstration yourself, open `buggy-app\cart.cjs` and replace `subtotalCents += line.priceCents;` with `subtotalCents += line.priceCents * line.quantity;`, then rerun the same checks. The workbench's safe whitespace fixer intentionally will not change this business rule.

You can also run `node cart.cjs` for a sample receipt or `node --test` for the same tests from either folder.
