# OMR Airlines v0.2.0

Status: **not yet compiled or tested on a server.** Back up the world first.

## Build
GitHub Actions builds on every push to main (or run it manually). Download the `OMR-Airlines-JAR` artifact.
Locally (Java 25): `gradle build` -> `build/libs/OMR-Airlines-0.2.0.jar`.

## Install (Paper 26.4.1)
Stop the server, back up, remove the old jar, copy the new jar to `plugins/`, start.

## Setup
1. `/aircraft wand`, mark two corners (leave the ground out).
2. Face the way the nose points: `/aircraft create plane1`
3. Stand on each seat: `/aircraft setseat plane1 pilot` / `passenger`
4. `/aircraft key plane1`, then `/aircraft takeoff plane1 confirm`
5. Passengers: `/aircraft seat plane1`

Controls: W/S speed, A/D turn, Space climb, Shift descend. Shift while stopped on the ground exits.

Other: `pilot <player> <id>`, `rekey <id>`, `front <id>`, `land <id>`, `restore <id>`, `delete <id> confirm`,
`airport create <name>`, `route create <name> <from> <to>`, `fly <route> <id>`.

## Limits
- Chests, signs, banners, beds and other tile entities are refused.
- Aircraft have no walkable floor; board with commands. No aircraft-to-aircraft collision.
- Collision samples one point per block, so it is approximate.
- The camera does not tilt. Autopilot takes off and lands vertically and does not route around obstacles.
- A restart sends every aircraft back to its airport.
