---
name: brain-query
description: Answers questions about the Financial Ledger and Digital Wallet API project using information stored in the team Second Brain.
---

# Brain Query

## Purpose

Answer questions about the Financial Ledger & Digital Wallet API project using information stored in the team's Second Brain (`brain/`).

## Instructions

When asked a question:

1. Search the relevant folders under `brain/` before answering.

2. Read the notes that are relevant to the question.

3. Prefer project-specific notes and approved decisions over general assumptions.

4. Use Obsidian links to identify connections between related notes.

5. Support technical explanations with references to the notes used.

6. Clearly distinguish documented facts from assumptions or suggestions.

7. If information is missing, say that it is not documented.

8. If two notes contain conflicting information, point out the conflict instead of choosing one silently.

9. Do not invent requirements, implementation details, or team decisions.

10. Keep answers simple, clear, and relevant to the question.


## Useful Locations

Search these folders under `brain/` when relevant:

- `brain/projects/` — Project requirements, stage reviews, defect log, and skill evaluations.

- `brain/resources/` — Technical research and reference notes.

- `brain/areas/` — Ongoing project knowledge.

- `brain/inbox/` — Notes that have not yet been organised.


## Research References

Relevant topics in `brain/resources/` include:

- [[double-entry-accounting]]

- [[monetary-precision]]

- [[api-idempotency-keys]]

- [[sqlite-acid-transactions-final]]

- [[sqlite-wal-mode]]

- [[race-conditions]]

- [[spring-transactional]]

- [[immutable-audit-trails-and-reversals]]

- [[ledger-reconciliation]]

- [[api-key-authentication]]


Use only the references relevant to the question.

## Output Format

When answering, provide:

- **Answer:** A direct response to the question.

- **Supporting notes:** Links to the notes used.

- **Gaps or conflicts:** Any missing or contradictory information, if applicable.


## Quality Check

Before responding, verify that:

- The answer is supported by the Second Brain (`brain/`).

- Relevant notes are linked.

- No unsupported facts are presented as confirmed.

- Missing information is clearly identified.
