# Changelog

## [0.8.0](https://github.com/rstreamlabs/rstream-java/compare/rstream-v0.7.0...rstream-v0.8.0) (2026-12-28)


### Features

* **tunnels:** negotiate guest access for published HTTP ([3a742cd](https://github.com/rstreamlabs/rstream-java/commit/3a742cda1e0cd95ac687e1cefde0df065891c270))
* **tunnels:** negotiate guest access for published HTTP ([b44b82f](https://github.com/rstreamlabs/rstream-java/commit/b44b82fc27c5f82e935bd2785fa138cdc31d56d4))


### Bug Fixes

* **inventory:** reconnect when Engine closes during TLS negotiation ([76a751b](https://github.com/rstreamlabs/rstream-java/commit/76a751bd2c47f596124626cbfeb40f75b8495ab6))
* **tunnels:** validate guest addresses and UTF-8 byte limits before publication ([6322fe2](https://github.com/rstreamlabs/rstream-java/commit/6322fe2f273c5351b90182d6293cce19bc3e3f26))


### Documentation

* explain when to upgrade the self-hosted Engine before the SDK ([c8e1f0d](https://github.com/rstreamlabs/rstream-java/commit/c8e1f0dfd9639bd725a0c489381dbd18d02e6c44))
* show the SDK introduction on the GitHub repository page ([ab6a3ae](https://github.com/rstreamlabs/rstream-java/commit/ab6a3aea39772451c24f9f7146dd27b24c1ee1cf))
* use the same Maven Central version in both Java introductions ([01e7676](https://github.com/rstreamlabs/rstream-java/commit/01e7676a03e81e0928af7daff06540b198f99996))

## [0.7.0](https://github.com/rstreamlabs/rstream-java/compare/rstream-v0.6.1...rstream-v0.7.0) (2026-12-12)


### Features

* issue scoped Engine tokens and obtain TURN credentials ([#36](https://github.com/rstreamlabs/rstream-java/issues/36)) ([d4e909a](https://github.com/rstreamlabs/rstream-java/commit/d4e909a070376241297779cb95abb654f501b90b))
* watch typed Engine inventory through reconnects ([8e70083](https://github.com/rstreamlabs/rstream-java/commit/8e700839959ad2b64e0125c1d6875ab5ac884838))


### Bug Fixes

* derive TURN credentials for scoped personal tokens ([4d6a3b2](https://github.com/rstreamlabs/rstream-java/commit/4d6a3b2b1f1cefb1678199f4455e0024826a23dc))
* keep TURN routing compatible with strict PAT readers ([675768c](https://github.com/rstreamlabs/rstream-java/commit/675768c0237629420e272ec2a43fedaac084d747))
* keep unbound TURN bearers off saved management endpoints ([3d77b2e](https://github.com/rstreamlabs/rstream-java/commit/3d77b2e54931372cedda5c876ed0526d6b8d2f1b))
* recognize relay allocation on scoped personal tokens ([4e49253](https://github.com/rstreamlabs/rstream-java/commit/4e4925363d522c38c984aaadea43fa0fac751e1a))


### Documentation

* build the first Java HTTP application on one page ([3094e47](https://github.com/rstreamlabs/rstream-java/commit/3094e47ad565b6dc5a8e3a4d33b9f883737c55e1))

## [0.6.1](https://github.com/rstreamlabs/rstream-java/compare/rstream-v0.6.0...rstream-v0.6.1) (2026-11-22)


### Documentation

* align Java onboarding with the published SDK ([98b9f01](https://github.com/rstreamlabs/rstream-java/commit/98b9f016fd3cad807995bb18e253e64316bd8b90))
* align repository guidance and agent entry points ([7cb5f7c](https://github.com/rstreamlabs/rstream-java/commit/7cb5f7ce03d14794b9bcdb51cd525143b06a3991))
* clarify the webhook receiver event catalog ([b92fb9f](https://github.com/rstreamlabs/rstream-java/commit/b92fb9f671401877a0deeeac9c5a7d1f21a6f702))
* keep public references independent of private repositories ([c856756](https://github.com/rstreamlabs/rstream-java/commit/c85675630082fa4eeb73d1e2ee83956d583f4eef))
* link CLI installation before Java setup ([d91afe5](https://github.com/rstreamlabs/rstream-java/commit/d91afe54f2baea19171647ea6466aa1e9ef48d51))
* name the maintainer CI and release guide explicitly ([750d528](https://github.com/rstreamlabs/rstream-java/commit/750d528ceda887df9f90624a6d62f201d5869b80))
* provide a complete Java application and source workflow ([ddc4768](https://github.com/rstreamlabs/rstream-java/commit/ddc47683f848a8be4d5c2a78f00db17c7f448414))

## [0.6.0](https://github.com/rstreamlabs/rstream-java/compare/rstream-v0.5.0...rstream-v0.6.0) (2026-11-05)


### Features

* **http:** expose optional tunnel CORS policies ([#21](https://github.com/rstreamlabs/rstream-java/issues/21)) ([c3e0970](https://github.com/rstreamlabs/rstream-java/commit/c3e0970bbc323ad007474a0805bebd25267002f8))


### Bug Fixes

* **release:** preserve component-prefixed Maven tags ([#26](https://github.com/rstreamlabs/rstream-java/issues/26)) ([b39d750](https://github.com/rstreamlabs/rstream-java/commit/b39d750d46a4a75798a4053dd740c996b70eb045))


### Documentation

* keep CORS guidance focused on usage ([#23](https://github.com/rstreamlabs/rstream-java/issues/23)) ([e369177](https://github.com/rstreamlabs/rstream-java/commit/e369177a81bb6ed73c39a2e5d6b60da21c9e1c78))

## [0.5.0](https://github.com/rstreamlabs/rstream-java/compare/rstream-v0.4.0...rstream-v0.5.0) (2026-08-15)


### Features

* **runtime:** negotiate bounded control liveness ([ecb4699](https://github.com/rstreamlabs/rstream-java/commit/ecb469966311273966d9ca91c733237e1252a345))
* **runtime:** negotiate bounded control liveness ([1dcf35a](https://github.com/rstreamlabs/rstream-java/commit/1dcf35a27dc67c3d9039a279ed930092cfee6510))


### Bug Fixes

* **runtime:** drain payloads across control loss ([2338627](https://github.com/rstreamlabs/rstream-java/commit/233862744ed0ca47f7a7260c8bbbfcbf8266de37))

## [0.4.0](https://github.com/rstreamlabs/rstream-java/compare/rstream-v0.3.0...rstream-v0.4.0) (2026-08-01)


### Features

* **edge:** release region-aware Java tunnels ([7d8c5c2](https://github.com/rstreamlabs/rstream-java/commit/7d8c5c23421b94858e7d7093e24b531f354e3703))
* **edge:** support region-aware tunnels ([faced07](https://github.com/rstreamlabs/rstream-java/commit/faced0708caa0dffb886f60b09fd593fa7227084))


### Bug Fixes

* **edge:** allow cross-region routing for every protocol ([f5ea65e](https://github.com/rstreamlabs/rstream-java/commit/f5ea65e2cef39e32829bb72a59e2d486bb4100b7))
* **examples:** preserve the Java 17 baseline ([2a0a169](https://github.com/rstreamlabs/rstream-java/commit/2a0a1694f22d6a321bb4a8ce6fa1d0340f62c304))


### Documentation

* organize internal documentation ([a336528](https://github.com/rstreamlabs/rstream-java/commit/a3365280fb075143e0cb92bdaa403f3f5506db1a))

## [0.3.0](https://github.com/rstreamlabs/rstream-java/compare/rstream-v0.2.0...rstream-v0.3.0) (2026-07-18)


### Features

* add published TCP tunnels ([b548952](https://github.com/rstreamlabs/rstream-java/commit/b548952ab80e711d996cc994e53baae4dbfc93c2))

## [0.2.0](https://github.com/rstreamlabs/rstream-java/compare/rstream-v0.1.0...rstream-v0.2.0) (2026-07-11)


### Features

* add automatic transport and datagram delivery metadata ([4c917c9](https://github.com/rstreamlabs/rstream-java/commit/4c917c92d009d853eccc8f85df6ffb620c1d64b2))

## 0.1.0 (2026-06-16)


### Features

* allow protocol hints on private tunnels ([75f111e](https://github.com/rstreamlabs/rstream-java/commit/75f111e4013110a71e4281c594ce15c48465b4d7))
