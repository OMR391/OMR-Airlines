# OMR Airlines v0.1.0 — Foundation

This is the first development scaffold for the OMR Airlines Paper plugin.

## Important
This build is **not a flying-aircraft plugin yet**. It only provides:
- A selector wand to mark two corners around an existing block-built aircraft.
- Aircraft registration saved in `plugins/OMRAirlines/config.yml`.
- A unique aircraft key item (Tripwire Hook with plugin data).
- Basic key recognition when right-clicking a block inside the registered aircraft bounds.

It does not move blocks, create seats, carry passengers, or provide flight controls yet. The existing build is not changed by registration.

## Requirements
- Java 25 JDK
- Paper 26.4.1 (the current target in this project)
- Gradle 8.14+ or a recent Gradle version compatible with Java 25

## Build
From this folder, run:

```bash
gradle build
```

The plugin JAR will be at:

`build/libs/OMR-Airlines-0.1.0.jar`

## Install
1. Back up the server/world first.
2. Stop the Paper server.
3. Upload `OMR-Airlines-0.1.0.jar` into the server's `plugins` folder.
4. Start the server.
5. Check the console for `OMR Airlines foundation enabled`.

## First test
1. Give yourself operator permission.
2. Run `/aircraft wand`.
3. Left-click one corner block around the plane.
4. Right-click the opposite corner block so the whole plane is inside the selection.
5. Run `/aircraft create airport1`.
6. Run `/aircraft key airport1`.
7. Right-click a block inside the registered aircraft bounds while holding the key.
8. Run `/aircraft info airport1` to inspect the saved registration.

Commands:
- `/aircraft wand`
- `/aircraft create <id>`
- `/aircraft key <id>`
- `/aircraft list`
- `/aircraft info <id>`

## Next development stage
After the registration and key test is verified on the actual server, implement a safe entity/display-based aircraft representation, seats, passenger synchronization, flight physics, and city routes. Test Java first, then Geyser/Bedrock when its server-version support is available.
