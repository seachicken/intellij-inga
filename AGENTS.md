# Agent instructions

## Commits

- When an AI coding agent contributes to a commit, append a Git co-author trailer for each contributing agent after a blank line in the commit message.
- Use the agent's documented co-author name and email address.

  ```text
  Co-authored-by: Agent Name <email@example.com>
  ```

## Releases

- Before releasing the plugin, replace the change notes in `src/main/resources/META-INF/plugin.xml` with the changes for that release.
