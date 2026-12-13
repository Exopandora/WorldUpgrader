package com.github.exopandora.worldupgrader

import net.minecraft.data.worldgen.features.TreeFeatures
import net.minecraft.data.worldgen.features.VegetationFeatures
import net.minecraft.resources.ResourceKey
import net.minecraft.world.level.Level
import net.minecraft.world.level.levelgen.feature.Feature
import net.minecraft.world.level.levelgen.structure.BuiltinStructures
import net.minecraft.world.level.levelgen.structure.Structure

val upgradeIndex = mapOf(
    "1.21.5" to VersionUpgrade(
        Level.OVERWORLD to LevelUpgrade(
            decorationUpgrades = setOf(
                oakDecorationUpgrade,
                fanyOakDecorationUpgrade,
                birchDecorationUpgrade,
                darkOakDecorationUpgrade,
                cactusDecorationUpgrade,
            ),
            featureUpgrades = setOf(
                VegetationFeatures.DRY_GRASS,
                VegetationFeatures.BUSH,
                VegetationFeatures.FIREFLY_BUSH,
                VegetationFeatures.WILDFLOWER,
                TreeFeatures.FALLEN_OAK_TREE,
                TreeFeatures.FALLEN_JUNGLE_TREE,
                TreeFeatures.FALLEN_SPRUCE_TREE,
                TreeFeatures.FALLEN_BIRCH_TREE,
                TreeFeatures.FALLEN_SUPER_BIRCH_TREE,
            ),
            entityUpgrades = setOf(
                chickenVariantUpgrade,
                cowVariantUpgrade,
                pigVariantUpgrade,
                wolfVariantUpgrade,
            ),
        ),
    ),
    "1.21.6" to VersionUpgrade(
        Level.NETHER to LevelUpgrade(
            structureUpgrades = setOf(
                netherFossilStructureUpgrade,
            ),
        ),
    ),
    "26.3" to VersionUpgrade(
        Level.OVERWORLD to LevelUpgrade(
            newStructures = setOf(
                BuiltinStructures.ABANDONED_CAMP_BAMBOO_JUNGLE,
                BuiltinStructures.ABANDONED_CAMP_BIRCH_FOREST,
                BuiltinStructures.ABANDONED_CAMP_CHERRY_GROVE,
                BuiltinStructures.ABANDONED_CAMP_DAPPLED_FOREST,
                BuiltinStructures.ABANDONED_CAMP_FLOWER_FOREST,
                BuiltinStructures.ABANDONED_CAMP_FOREST,
                BuiltinStructures.ABANDONED_CAMP_MEADOW,
                BuiltinStructures.ABANDONED_CAMP_OLD_GROWTH_BIRCH_FOREST,
                BuiltinStructures.ABANDONED_CAMP_OLD_GROWTH_PINE_TAIGA,
                BuiltinStructures.ABANDONED_CAMP_OLD_GROWTH_SPRUCE_TAIGA,
                BuiltinStructures.ABANDONED_CAMP_PALE_GARDEN,
                BuiltinStructures.ABANDONED_CAMP_SAVANNA,
                BuiltinStructures.ABANDONED_CAMP_SNOWY_TAIGA,
                BuiltinStructures.ABANDONED_CAMP_SPARSE_JUNGLE,
                BuiltinStructures.ABANDONED_CAMP_SWAMP,
                BuiltinStructures.ABANDONED_CAMP_TAIGA,
                BuiltinStructures.ABANDONED_CAMP_WINDSWEPT_FOREST,
                BuiltinStructures.ABANDONED_CAMP_WOODED_BADLANDS,
            ),
        ),
    ),
)

data class VersionUpgrade(
    private val dimension2upgrades: Map<ResourceKey<Level>, LevelUpgrade>
) {
    constructor(vararg pairs: Pair<ResourceKey<Level>, LevelUpgrade>) : this(mapOf(*pairs))
    
    operator fun get(dimensionKey: ResourceKey<Level>): LevelUpgrade? =
        dimension2upgrades[dimensionKey]
    
    fun merge(other: VersionUpgrade): VersionUpgrade {
        val result = dimension2upgrades.toMutableMap()
        other.dimension2upgrades.forEach { (key, upgrade) ->
            result.compute(key) { _, v ->
                v?.merge(upgrade) ?: upgrade
            }
        }
        return VersionUpgrade(result)
    }
    
    fun isEmpty() =
        dimension2upgrades.isEmpty() || dimension2upgrades.values.all { it.isEmpty() }
    
    companion object {
        val EMPTY = VersionUpgrade()
    }
}

data class LevelUpgrade(
    val decorationUpgrades: Set<DecorationUpgrade> = emptySet(),
    val featureUpgrades: Set<ResourceKey<Feature>> = emptySet(),
    val entityUpgrades: Set<EntityUpgrade> = emptySet(),
    val structureUpgrades: Set<StructureUpgrade> = emptySet(),
    val newStructures: Set<ResourceKey<Structure>> = emptySet(),
) {
    fun merge(other: LevelUpgrade) =
        LevelUpgrade(
            decorationUpgrades + other.decorationUpgrades,
            featureUpgrades + other.featureUpgrades,
            entityUpgrades + other.entityUpgrades,
            structureUpgrades + other.structureUpgrades,
            newStructures + other.newStructures,
        )
    
    fun isEmpty() =
        decorationUpgrades.isEmpty()
            && featureUpgrades.isEmpty()
            && entityUpgrades.isEmpty()
            && structureUpgrades.isEmpty()
            && newStructures.isEmpty()
}

sealed interface Upgrade
