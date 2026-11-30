---
description: Style guidelines for writing GitHub Issues.
---

# GitHub Issue Style Guide

When writing or creating a GitHub Issue for this repository, follow these structure, language, and diagram rules.

## Structure

1. **## Context**: Explain the problem or feature and why it matters.
2. **## Implementation Plan**: Break down the solution logically by component, onion layer, or concrete steps.
3. **## Acceptance Criteria**: End with a Markdown checkbox list (`- [ ]`) of clear, testable requirements.
4. **Blocked By**: If another issue blocks this one, add **Blocked By:** `#123` near the end of the Context section.

## Writing Style

- Use plain, human-readable language that stays technically accurate. Avoid overcomplicated phrasing and unnecessary jargon.
- Write in active voice (e.g., "The parser drops invalid packets" instead of "Invalid packets are dropped by the parser").
- Keep sentences short and direct. Express one idea per sentence and avoid chaining multiple subordinate clauses or extra phrases.
- Format code references (files, classes, functions, variables) with inline code blocks.

## Diagrams

- Prefer Mermaid diagrams (` ```mermaid `) whenever a visual makes the issue easier to understand.
- Use them for control flows (`flowchart` or `sequenceDiagram`), class structures (`classDiagram`), or component dependencies (`flowchart`).
- Add diagrams only when they clarify the design; skip them for trivial changes.
