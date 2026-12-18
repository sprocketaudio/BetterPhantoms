# Better Phantoms

Better Phantoms is a NeoForge mod that moves phantoms out of the Overworld and turns them into an End-focused threat.

## Features

- Prevents phantoms from entering the Overworld, including spawns from other mods.
- Disables insomnia-triggered phantom spawning.
- Adds crystal-triggered phantom waves during the Ender Dragon fight.
- Applies a short frenzy to active fight phantoms when the final crystal is destroyed.
- Enables natural End phantom spawning only after the dragon has been defeated.
- Increases phantom pressure near End Cities.
- Keeps Phantom Membrane drops unchanged.
- Reduces Elytra repair efficiency from Phantom Membrane (configurable).

## Changes in 1.0.1

- Phantoms now check for End Cities in loaded chunks, avoiding the lag spikes that could occur when they searched for distant structures.
- Fixed an extra phantom spawning when a patrol had one space left. Both flight layers now count towards the local limit of 2 in the open End and 10 near End Cities.
- Dragon fight phantoms now remember which fight they belong to and when their frenzy should end, even if their chunk unloads.
- The End City dive speed setting now changes how fast phantoms swoop. Frenzied phantoms also dive faster, while patrol speed stays the same.
- Phantoms now lose interest when their target leaves the dimension.
- Repairing Elytra with Phantom Membranes once again increases the cost of future anvil work and respects the survival limit of 40 levels. The default repair amount is still 65 durability per membrane.

## Supported Versions

This repository keeps both supported development tracks in one place:

- `mc-1.21.1/` targets Minecraft `1.21.1`, NeoForge `21.1.x`, and Java `21`.
- `mc-26.1.2/` targets Minecraft `26.1.2`, NeoForge `26.1.2.x`, and Java `25`.

## Requirements

- A Java runtime matching the version folder you are working in.
- NeoForge for the matching Minecraft target.

## Configuration

Use `config/betterphantoms-common.toml` in your instance or server directory. Existing settings carry over to 1.0.1.

- `endCityDiveSpeedBonus` defaults to `0.12` for a 12% increase during a swoop. Set it to `0` for normal dive speed near cities.
- `activeFightPhantomCap` defaults to `10`. Returning phantoms rejoin their original fight if a slot is available. If the fight has ended or the wave is full, they return as ordinary phantoms.
- `frenzyDurationSeconds` defaults to `12`. The timer follows world time while a phantom is unloaded. Older phantoms without a saved fight identifier lose their old fight bonuses.
- `elytraRepairEffectiveness` defaults to `0.6`. Set it to `1.0` for the vanilla repair amount.

### Other settings

- Overworld spawn disable toggle
- Insomnia spawn disable toggle
- Dragon fight wave toggle and size range
- Post-dragon End spawning toggle and weights
- Patrol altitude

## Repository Layout

- `mc-1.21.1/` contains the `1.21.1` implementation.
- `mc-26.1.2/` contains the `26.1.2` implementation.
- Root-level docs and CI are shared across both version folders.
