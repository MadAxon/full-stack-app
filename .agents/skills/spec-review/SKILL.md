---
name: spec-review
description: >-
  Runs a clean-context subagent to audit current uncommitted changes against
  the project specifications (specs/*, ARCHITECTURE.md) and AGENTS.md rules.
  Use when the user asks for a spec review or code-vs-spec check, including
  short Russian prompts like «сделай ревью текущих изменений», «проверь изменения по спеке»,
  or «сверь код со спецификацией».
---

# Spec Review (Clean-Context Subagent)

Always execute this review in a **clean-context subagent** so prior conversation history never biases the audit.

## Workflow

1. Read the subagent instruction file [subagent.md](./subagent.md).
2. Define the specialized subagent via `define_subagent`:
   - `name`: `spec-reviewer`
   - `description`: `Clean-context read-only reviewer that audits uncommitted git changes against specs/ and AGENTS.md.`
   - `system_prompt`: the full contents of [subagent.md](./subagent.md)
   - `enable_write_tools`: `true` (required solely so the subagent can run read-only `git status` / `git diff` / search commands; its system prompt strictly forbids modifying files or mutating state)
   - `enable_subagent_tools`: `false`
   - `enable_mcp_tools`: `false`
3. Invoke the subagent via `invoke_subagent`:
   - `TypeName`: `spec-reviewer`
   - `Role`: `Spec Compliance Reviewer`
   - `Model`: `inherit`
   - `Workspace`: `inherit`
   - `Prompt`: forward the user's brief request verbatim (for example, `Сделай ревью текущих изменений`) plus any optional user focus if provided.
4. Wait for the subagent to finish without polling, then present its report verbatim (or preserving all findings, severity levels, file/line references, and spec citations). Do **not** auto-edit code during the review unless the user explicitly asks to fix the findings afterward.
