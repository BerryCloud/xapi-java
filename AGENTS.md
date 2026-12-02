# Repository instructions

## Architecture and code

- `xapi-model/` owns the immutable xAPI models, fluent builders, Jakarta Bean Validation constraints, and Jackson serialization. Preserve public API and wire compatibility unless the task calls for a change. Consult the applicable [xAPI specification](https://github.com/adlnet/xAPI-Spec) section when changing protocol behavior.
- `xapi-client/` owns reactive Learning Record Store (LRS) communication through Spring WebClient. Use the existing request builders and MockWebServer tests when changing HTTP behavior.
- `xapi-model-spring-boot-starter/` owns model validation auto-configuration under `xapi.model.*`. `samples/` contains usage examples and the example LRS in `samples/xapi-server/`.
- Follow Google Java Style and the conventions in the affected module. Document new and changed public APIs in Javadoc and update the [README](README.md) or relevant sample when usage changes. See [CONTRIBUTING.md](CONTRIBUTING.md) for contributor guidance.
- Review SonarCloud annotations on the latest PR commit and address actionable code-style findings even when the quality gate passes.

## Build and validation

Use JDK 25 and the Maven Wrapper from the repository root. Format Java changes before committing. Run the full build, including tests and CheckStyle, for code changes.

```sh
./mvnw com.spotify.fmt:fmt-maven-plugin:format
./mvnw clean verify
git diff --check
```

- Add tests for new behavior and regression coverage for bug fixes. Follow the module's JUnit Jupiter and Hamcrest patterns. For a focused run, use `./mvnw -pl <module> -am test`.
- Use Given–When–Then for test structure and for the test name or `@DisplayName`. Reserve Given for existing system state the scenario depends on, such as a statement already stored in the LRS. Use When–Then for scenarios with no existing state, including tests that only prepare inputs for the action.
- Keep setup, the operation under test, and assertions easy to distinguish. Prepare test inputs before `assertThrows` so its lambda calls only the operation expected to throw.
- For public API or Javadoc changes, follow the [PR workflow](.github/workflows/maven_pull_request.yml) for the Javadoc check. For changes affecting example LRS conformance, inspect the results of the [xAPI 1.0.3 conformance workflow](.github/workflows/lrs-conformance.yml).
- State which relevant checks you could not run and what blocked them.

## Pull requests

- Target `BerryCloud/xapi-java:main` and leave PRs you open for a human to review and merge, even after all required checks pass.
- Apply `bug` for bug fixes, `documentation` for documentation changes, and `enhancement` for new features or improvements. Apply multiple labels when relevant.
- Use plain, imperative PR titles suitable for squash commit subjects. Use plain, descriptive commit messages. Keep both unprefixed.
- Use the [PR template](.github/pull_request_template.md). Write the **Summary** as the body of the squash commit. Explain why the change was made and what changed. Include `Resolves #<number>` when the PR closes an issue. Keep the summary current.
- Keep PR descriptions limited to commit-message content. Do not include validation sections, test commands or results, manual testing instructions, labels, or other review and process details. Put all details that do not belong in the squash commit message in PR comments instead.
- Before creating or updating a PR, remove all HTML comments from the description, including template guidance.
- When opening or updating a PR, keep a separate comment headed `## Manual testing instructions` with concise steps and expected results for behavior GitHub Actions does not cover. Name the sample, LRS, or configuration needed when applicable. If there are no manual steps, write `No manual testing is necessary.`
- Before posting revised manual testing instructions, minimize all previous comments with that heading using GitHub’s `OUTDATED` reason. Preserve the previous comments so reviewers can expand them if needed.
