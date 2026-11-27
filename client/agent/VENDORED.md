# Vendored DeepSeek Harness

Upstream: https://github.com/deepseek-ai/deepseek-harness

Pinned release: `dsh-v0.2.2-rc.3`, commit `38a6a5c965aa99ab525161efb7cc5cf1fe62fced`.

The private source repository includes the 25 unchanged upstream packages used by our worker and contract-agent bundles, their package manifests, the upstream MIT license and third-party notices. It also includes the matching Cordis, Cosmokit and Schemastery source libraries, their licenses, and the upstream `tsconfig.base.json` source aliases. The package list is recorded in `vendor-manifest.json`. Unused upstream applications, website, benchmarks and test fixtures are not part of this distribution.

`build-contract-intake.mjs` resolves the included TypeScript sources directly. Third-party runtime dependencies and the Windows native addon come from the versions pinned by `package-lock.json`; run `npm --prefix agent ci` from the client directory before building.

The source aliases are required: the published npm `@deepseek-ai/cordis@4.1.0` does not contain the same `FiberState` export as the source pinned by this Harness release. Do not replace those source libraries with a cached or manually edited `node_modules` copy.

The vendored source is not a separate Git checkout. There is one product repository and one active client implementation.
