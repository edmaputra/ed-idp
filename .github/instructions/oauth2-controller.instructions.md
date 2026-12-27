---
description: "Guidance for controller and web-layer edits in ed-idp"
applyTo: "ed-idp-core/src/main/java/io/github/edmaputra/edidp/**/*Controller.java,ed-idp-core/src/test/java/io/github/edmaputra/edidp/**,ed-idp-ui/src/main/java/io/github/edmaputra/edidp/ui/controller/**,ed-idp-ui/src/main/java/io/github/edmaputra/edidp/ui/api/**"
---

Keep controller code thin and delegate business rules to slice services in `ed-idp-core` (for example
`tokens/introspection/IntrospectTokenService`, `consent/AuthorizationConsentService`,
`users/DefaultUserSelfService`). Follow the rules in
[`.agents/rules/java-kotlin/modulith-architecture.md`](../../.agents/rules/java-kotlin/modulith-architecture.md)
and [`.agents/rules/java-kotlin/api-conventions.md`](../../.agents/rules/java-kotlin/api-conventions.md).

For OAuth2 and OIDC endpoint changes, follow the behaviors documented in
[docs/features/01-oauth2-authorization-server.md](../../docs/features/01-oauth2-authorization-server.md)
and [docs/features/02-openid-connect.md](../../docs/features/02-openid-connect.md), and keep redirects, scopes,
and tenant handling consistent with the existing auth-server flows.

Do not introduce direct dependencies from controllers into repositories, entities, or domain internals. If a
controller needs data or decisions, add or reuse a slice service/port and respect the slice's
`@ApplicationModule(allowedDependencies = ...)` declaration.

For tests in these paths, use Mockito + AssertJ for unit coverage, and extend
[`AuthServerIntegrationTests`](../../ed-idp-core/src/test/java/io/github/edmaputra/edidp/integration/AuthServerIntegrationTests.java)
for HTTP/token flow coverage. Browser and protocol E2E tests belong in `ed-idp-e2e` (`*E2EIT`, Selenide Page Objects).

When adjusting auth flows, run a focused Maven test command for the touched class or slice before widening validation.
