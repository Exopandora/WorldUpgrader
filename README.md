# World Upgrader
This mod upgrades worlds that were generated in older versions of Minecraft such that they look like they were generated in the most recent version of Minecraft.

## Supported Upgrades
This mod supports upgrading worlds with features that were introduced in the following versions.

### 1.21.5
#### Decorations
- Bushes
- Cactus flowers
- Dry grass
- Fallen trees
- Firefly bushes
- Leaf litter
- Tall dry grass
- Wildflowers

#### Entities
- Cow variants
- Chicken variants
- Pig variants
- Wolf variants

### 1.21.6
#### Structures
- Nether fossils (Dried Ghasts)

### 26.3
#### Structures
- Abandoned camps

## How to upgrade a world
> [!WARNING]
> The upgrade process is not idempotent!

> [!IMPORTANT]
> Before you can upgrade your world, you need to align the storage format to the latest version.
> This can be done in the Minecraft client by clicking the "Optimize World" option in the world settings or by passing the `--forceUpgrade` parameter in a server environment.

The set of upgrades that will be applied to a world can be controlled via the JVM argument `-Dworldupgrader.versions`.
It accepts a list of comma-separated Minecraft versions.
For example, the JVM argument `-Dworldupgrader.versions=1.21.5,1.21.6` will apply all upgrades for Minecraft versions 1.21.5 and 1.21.6.

1. Install [fabric-language-kotlin](https://github.com/FabricMC/fabric-language-kotlin/)
2. Build the mod `gradlew build`
3. Install the mod
4. Add the JVM argument explained above to your launcher profile or server command
5. Load the world you want to upgrade (this may take long time!)
6. Uninstall the mod
7. Remove the JVM argument from your launcher profile or server command

Individual upgrade types can be controlled via the following JVM arguments:

| Property                                    | Description                                             | Default value |
|---------------------------------------------|---------------------------------------------------------|---------------|
| `worldupgrader.decoration_upgrades.enabled` | Whether to upgrade decorations (e.g. leaf litter).      | `true`        |
| `worldupgrader.feature_upgrades.enabled`    | Whether to upgrade features (e.g. firefly bushes).      | `true`        |
| `worldupgrader.entity_upgrades.enabled`     | Whether to upgrade entities (e.g. chicken variants).    | `true`        |
| `worldupgrader.structure_upgrades.enabled`  | Whether to upgrade decorations (e.g. nether fossils).   | `true`        |
| `worldupgrader.new_structures.enabled`      | Whether to place new structures (e.g. abandoned camps). | `false`       |
