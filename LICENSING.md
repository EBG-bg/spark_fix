# Licensing

The repository uses two licenses with file-level scope:

| Work | License | Scope |
| --- | --- | --- |
| Existing source and bug/compatibility fixes | CC0-1.0 | The default for files without an explicit SPDX license header; see [LICENSE](LICENSE). |
| New or updated integration functionality | MIT | Only source files explicitly marked `SPDX-License-Identifier: MIT`; see [LICENSE-MIT](LICENSE-MIT). |

This policy applies to changes made from **2026-12-06** onward. It does not change the license of previously published versions or relicense existing code by itself.

## Marking MIT integration files

Add these lines to each new or feature-updated integration source file licensed under MIT:

```text
SPDX-License-Identifier: MIT
SPDX-FileCopyrightText: 2026 DianBing
```

Use the comment syntax required by the file type. Keep integration implementation in clearly scoped files so a pure bug fix can remain under CC0. If one file must contain both a feature update and a bug fix, split the changes into separate files where practical. A pure fix in a MIT-marked file must be isolated in a separate CC0 file if it needs to remain CC0; never silently change its license category.

Third-party code and assets are not relicensed by this policy. Their upstream notices and terms continue to apply.
