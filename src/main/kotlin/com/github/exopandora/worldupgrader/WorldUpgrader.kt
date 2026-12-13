package com.github.exopandora.worldupgrader

import com.github.exopandora.worldupgrader.mixin.*
import com.google.common.base.Suppliers
import it.unimi.dsi.fastutil.ints.IntArraySet
import it.unimi.dsi.fastutil.ints.IntSet
import it.unimi.dsi.fastutil.objects.ObjectArraySet
import net.minecraft.CrashReport
import net.minecraft.ReportedException
import net.minecraft.core.*
import net.minecraft.core.registries.Registries
import net.minecraft.nbt.CompoundTag
import net.minecraft.nbt.ListTag
import net.minecraft.nbt.NbtIo
import net.minecraft.resources.Identifier
import net.minecraft.resources.ResourceKey
import net.minecraft.server.MinecraftServer
import net.minecraft.server.level.ServerChunkCache
import net.minecraft.server.level.ServerLevel
import net.minecraft.world.level.ChunkPos
import net.minecraft.world.level.Level
import net.minecraft.world.level.StructureManager
import net.minecraft.world.level.biome.*
import net.minecraft.world.level.biome.FeatureSorter.StepFeatureData
import net.minecraft.world.level.chunk.ChunkAccess
import net.minecraft.world.level.chunk.ChunkGeneratorStructureState
import net.minecraft.world.level.chunk.LevelChunk
import net.minecraft.world.level.chunk.storage.RegionFile
import net.minecraft.world.level.chunk.storage.RegionFileStorage
import net.minecraft.world.level.levelgen.*
import net.minecraft.world.level.levelgen.densityfunction.SamplerContext
import net.minecraft.world.level.levelgen.feature.Feature
import net.minecraft.world.level.levelgen.placement.FeaturePlacer
import net.minecraft.world.level.levelgen.structure.Structure
import net.minecraft.world.level.levelgen.structure.StructureSet
import net.minecraft.world.level.levelgen.structure.StructureSet.StructureSelectionEntry
import net.minecraft.world.level.levelgen.structure.templatesystem.StructureTemplateManager
import org.slf4j.LoggerFactory
import java.nio.file.Files
import java.nio.file.Path
import java.util.*
import java.util.function.Supplier
import java.util.stream.Collectors
import kotlin.Boolean
import kotlin.io.path.name
import kotlin.math.max

private val logger = LoggerFactory.getLogger(DecorationUpgrade::class.java.simpleName)

fun upgrade(server: MinecraftServer) {
    val versionsToUpgrade = System.getProperty("worldupgrader.versions", "").split(",").toSet()
    val versionUpgrades = compileUpgrades(versionsToUpgrade)
    if (versionUpgrades.isEmpty()) {
        logger.info("Skipping world upgrades because no valid versions were specified")
        return
    }
    val levelUpgradeMask = LevelUpgradeMask(
        decorationUpgrades = systemPropertyBoolean("worldupgrader.decoration_upgrades.enabled", true),
        featureUpgrades = systemPropertyBoolean("worldupgrader.feature_upgrades.enabled", true),
        entityUpgrades = systemPropertyBoolean("worldupgrader.entity_upgrades.enabled", true),
        structureUpgrades = systemPropertyBoolean("worldupgrader.structure_upgrades.enabled", true),
        newStructures = systemPropertyBoolean("worldupgrader.new_structures.enabled", false),
    )
    logger.info("Upgrading worlds with feature set {} with {}", versionsToUpgrade.joinToString(), levelUpgradeMask)
    val registryAccess = server.registryAccess()
    val biome2features = createBiomeFeatureMap(registryAccess)
    val biomeRegistry = registryAccess.lookupOrThrow(Registries.BIOME)
    biome2features.forEach { (biome, features) ->
        logger.info("${biomeRegistry.getKey(biome)}=${features.joinToString(",")}")
    }
    server.levelKeys().forEach { dimensionKey ->
        val levelUpgrade = versionUpgrades[dimensionKey]?.let(levelUpgradeMask::apply)
        if (levelUpgrade?.isEmpty() == false) {
            upgradeLevel(server, dimensionKey, levelUpgrade, biomeRegistry, biome2features)
        }
    }
    logger.info("Done upgrading worlds")
}

data class LevelUpgradeMask(
    val decorationUpgrades: Boolean,
    val featureUpgrades: Boolean,
    val entityUpgrades: Boolean,
    val structureUpgrades: Boolean,
    val newStructures: Boolean,
) {
    fun apply(levelUpgrade: LevelUpgrade): LevelUpgrade =
        LevelUpgrade(
            decorationUpgrades = levelUpgrade.decorationUpgrades.takeIf { decorationUpgrades }.orEmpty(),
            featureUpgrades = levelUpgrade.featureUpgrades.takeIf { featureUpgrades }.orEmpty(),
            entityUpgrades = levelUpgrade.entityUpgrades.takeIf { entityUpgrades }.orEmpty(),
            structureUpgrades = levelUpgrade.structureUpgrades.takeIf { structureUpgrades }.orEmpty(),
            newStructures = levelUpgrade.newStructures.takeIf { newStructures }.orEmpty(),
        )
}

private fun systemPropertyBoolean(name: String, default: Boolean): Boolean {
    val property = System.getProperty(name, "")
    if (property.isEmpty()) {
        return default
    }
    return property.toBooleanStrictOrNull() ?: default
}

private fun compileUpgrades(versions: Set<String>): VersionUpgrade =
    versions.sorted()
        .mapNotNull { upgradeIndex[it] }
        .reduceOrNull(VersionUpgrade::merge)
        ?: VersionUpgrade.EMPTY

private fun createBiomeFeatureMap(
    registryAccess: RegistryAccess
): Map<Biome, Set<ResourceKey<Feature>>> {
    val configuredFeatureRegistry = registryAccess.lookupOrThrow(Registries.FEATURE)
    return registryAccess.lookupOrThrow(Registries.BIOME).associateWith { biome ->
        biome.generationSettings.features().stream()
            .flatMap { it.stream() }
            .map { it.value() }
            .flatMap { it.features }
            .map { configuredFeatureRegistry.getResourceKey(it.value()) }
            .filter { it.isPresent }
            .map { it.get() }
            .collect(Collectors.toSet())
    }
}

private fun createBiome2upgrades(
    levelUpgrade: LevelUpgrade,
    biome2features: Map<Biome, Set<ResourceKey<Feature>>>
) = biome2features.mapValues { (_, features) ->
        UpgradeSet(
            levelUpgrade.decorationUpgrades.filter { upgrade -> upgrade.features.intersect(features).isNotEmpty() }.toSet(),
            features.intersect(levelUpgrade.featureUpgrades)
        )
    }
    .filterValues { it.decorationUpgrades.isNotEmpty() || it.featureUpgrades.isNotEmpty() }

private fun upgradeLevel(
    server: MinecraftServer,
    dimension: ResourceKey<Level>,
    levelUpgrade: LevelUpgrade,
    biomeRegistry: Registry<Biome>,
    biome2features: Map<Biome, Set<ResourceKey<Feature>>>
) {
    val level = server.getLevel(dimension)!!
    val biome2upgrades = createBiome2upgrades(levelUpgrade, biome2features)
    logger.info("${level.dimension().identifier()} biomes to upgrades:")
    biome2upgrades.forEach { (biome, features) ->
        logger.info("${biomeRegistry.getKey(biome)}=${features}")
    }
    val chunkCache = level.chunkSource
    val chunkMap = chunkCache.chunkMap
    val regionFileStorage = (chunkMap.chunkScanner() as IOWorkerAccessor).storage
    val storageSource = (server as MinecraftServerAccessor).storageSource
    val dimensionPath = storageSource.getDimensionPath(level.dimension())
    
    if (levelUpgrade.entityUpgrades.isNotEmpty()) {
        val entityUpgrades = levelUpgrade.entityUpgrades.associateBy { it.entityId }
        val entityRegionFileStorage = (((((level as ServerLevelAccessor).entityManager as PersistentEntitySectionManagerAccessor<*>).permanentStorage as EntityStorageAccessor).simpleRegionStorage as SimpleRegionStorageAccessor).worker as IOWorkerAccessor).storage
        forEachChunk(server, chunkCache, dimensionPath.resolve("entities"), entityRegionFileStorage) { chunkPos, regionFile ->
            upgradeEntities(chunkPos, regionFile, level, entityUpgrades)
        }
    }
    if (biome2upgrades.isNotEmpty() || levelUpgrade.structureUpgrades.isNotEmpty() || levelUpgrade.newStructures.isNotEmpty()) {
        val generatorConfig = GeneratorConfig.of(level)
        val structureRegistry = server.registryAccess().lookupOrThrow(Registries.STRUCTURE)
        val structureUpgrades = levelUpgrade.structureUpgrades.flatMap { upgrade -> upgrade.structures.map { it to upgrade } }
            .groupBy({ it.first }, { it.second })
            .mapKeys { (key, _) -> structureRegistry.getValueOrThrow(key) }
        forEachChunk(server, chunkCache, dimensionPath.resolve("region"), regionFileStorage) { chunkPos, _ ->
            upgradeChunk(level, level.chunkAt(chunkPos), generatorConfig, biome2upgrades, structureUpgrades, levelUpgrade.newStructures)
        }
    }
}

private fun upgradeEntities(
    chunkPos: ChunkPos,
    regionFile: RegionFile,
    level: ServerLevel,
    entityUpgrades: Map<Identifier, EntityUpgrade>
) {
    logger.info("Upgrading entities in chunk $chunkPos")
    val chunkTag = regionFile.getChunkDataInputStream(chunkPos)
        ?.use(NbtIo::read)
        ?: return
    val entities = chunkTag.getListOrEmpty("Entities")
        .takeIf { it.isNotEmpty() }
        ?.map { it as CompoundTag }
        ?: return
    val chunk = lazy { level.chunkAt(chunkPos) }
    upgradeEntities(level, chunk, entities, entityUpgrades)
    chunkTag.put("Entities", ListTag(entities))
    regionFile.getChunkDataOutputStream(ChunkPos(chunkPos.x % 32, chunkPos.z % 32))
        .use { dataOutput -> NbtIo.write(chunkTag, dataOutput) }
}

private fun upgradeEntities(
    level: ServerLevel,
    chunk: Lazy<LevelChunk>,
    entities: List<CompoundTag>,
    entityUpgrades: Map<Identifier, EntityUpgrade>
) {
    entities.forEach { entity ->
        entity.getString("id")
            .map { entityId -> entityUpgrades[Identifier.parse(entityId)] }
            .ifPresent { upgrade -> upgrade.upgrade(chunk.value, entity, level) }
    }
}

private val mcaPattern = Regex("""r\.(-?\d+).(-?\d+)\.mca""").toPattern()

private fun forEachChunk(
    server: MinecraftServer,
    chunkSource: ServerChunkCache,
    dimensionPath: Path,
    regionFileStorage: RegionFileStorage,
    consumer: (ChunkPos, RegionFile) -> Unit
) {
    if (!Files.exists(dimensionPath)) return
    Files.list(dimensionPath).forEach { mca ->
        val matcher = mcaPattern.matcher(mca.name)
        if (!matcher.matches()) {
            return@forEach
        }
        logger.info("Upgrading mca ${mca.name}")
        try {
            val regionOffsetX = matcher.group(1).toInt()
            val regionOffsetZ = matcher.group(2).toInt()
            val regionOffset = ChunkPos(regionOffsetX, regionOffsetZ)
            val fromChunkPos = ChunkPos.ZERO.atRegionOffset(regionOffset)
            val toChunkPos = ChunkPos(31, 31).atRegionOffset(regionOffset)
            @Suppress("CAST_NEVER_SUCCEEDS")
            val regionFile = (regionFileStorage as RegionFileStorageAccessor).invokeGetRegionFile(fromChunkPos, false)
            val positions = ChunkPos.rangeClosed(fromChunkPos, toChunkPos)
                .filter { chunkPos -> regionFile.hasChunk(chunkPos) }
                .collect(Collectors.toList())
            positions.forEach { chunkPos -> consumer(chunkPos, regionFile) }
            regionFileStorage.flush()
            while ((chunkSource.chunkMap as ChunkMapAccessor).updatingChunkMap.size > 3000) {
                chunkSource.tick({ true }, true)
                (server as BlockableEventLoopAccessor).invokeRunAllTasks()
                with(server as MinecraftServerAccessor) {
                    setWaitingForNextTick(true)
                    try {
                        server.managedBlock { server.pendingTasksCount == 0 }
                    } finally {
                        setWaitingForNextTick(false)
                    }
                }
            }
            server.saveAllChunks(true, true, true)
        } catch (e: Throwable) {
            logger.error("Error", e)
        }
    }
}

private fun upgradeChunk(
    level: ServerLevel,
    chunk: LevelChunk,
    generatorConfig: GeneratorConfig,
    biome2upgrades: Map<Biome, UpgradeSet>,
    structure2upgrades: Map<Structure, List<StructureUpgrade>>,
    newStructures: Set<ResourceKey<Structure>>,
) {
    logger.info("Upgrading chunk ${level.dimension().identifier()} ${chunk.pos}")
    
    if (structure2upgrades.isNotEmpty() && chunk.allReferences.isNotEmpty()) {
        structure2upgrades.forEach { (structure, structureUpgrades) ->
            chunk.getStartForStructure(structure)?.let { structureStart ->
                structureUpgrades.forEach { it.upgrade(chunk, level, structureStart) }
            }
        }
    }
    
    val worldgenRandom = WorldgenRandom(XoroshiroRandomSource(RandomSupport.generateUniqueSeed()))
    val biomes: MutableSet<Holder<Biome>> = ObjectArraySet()
    
    val newFeatures =
        if (biome2upgrades.isNotEmpty()){
            ChunkPos.rangeClosed(chunk.pos, 1).forEach { chunkPos ->
                for (levelChunkSection in level.chunkAt(chunkPos).sections) {
                    levelChunkSection.biomes.getAll(biomes::add)
                }
            }
            biomes.retainAll(generatorConfig.biomeSource.possibleBiomes())
            biomes.asSequence()
                .mapNotNull { biome2upgrades[it.value()] }
                .flatMap { it.featureUpgrades }
                .toSet()
        } else {
            emptySet()
        }
    
    if (newStructures.isNotEmpty()) {
        createStructures(
			registryAccess = level.registryAccess(),
			state = (level.chunkSource.chunkMap as ChunkMapAccessor).chunkGeneratorState,
			structureManager = level.structureManager(),
			centerChunk = chunk,
			structureTemplateManager = level.server.structureTemplateManager,
			level = level,
        )
        // convert structure starts to structure references
        level.chunkSource.generator.createReferences(level, level.structureManager(), chunk)
    }
    
    if (newFeatures.isNotEmpty() || newStructures.isNotEmpty()) {
        placeFeatures(newFeatures, newStructures, chunk, level, biomes, generatorConfig, worldgenRandom)
    }
    
    if (biome2upgrades.isEmpty()) return
    
    ChunkPos.rangeClosed(ChunkPos.ZERO, ChunkPos(3, 3)).forEach { subSectionInChunkPos ->
        val subSectionWorldOriginX = chunk.pos.getBlockX(subSectionInChunkPos.x shl 2)
        val subSectionWorldOriginZ = chunk.pos.getBlockZ(subSectionInChunkPos.z shl 2)
        val subSectionWorldSurfaceY = chunk.getHeight(Heightmap.Types.WORLD_SURFACE, subSectionWorldOriginX, subSectionWorldOriginZ)
        val subSectionBlockPos = BlockPos(subSectionWorldOriginX, subSectionWorldSurfaceY, subSectionWorldOriginZ).mutable()
        val biome = level.getBiome(subSectionBlockPos)
        val upgrades = biome2upgrades[biome.value()]?.decorationUpgrades ?: return@forEach
        val from = ChunkPos(subSectionWorldOriginX, subSectionWorldOriginZ)
        val to = ChunkPos(subSectionWorldOriginX + 3, subSectionWorldOriginZ + 3)
        ChunkPos.rangeClosed(from, to).forEach { posInSubSection ->
            val height = chunk.getHeight(Heightmap.Types.WORLD_SURFACE, posInSubSection.x, posInSubSection.z)
            val testPos = BlockPos(posInSubSection.x, height, posInSubSection.z)
            for (upgrade in upgrades) {
                val state = chunk.getBlockState(testPos)
                val resultPos = upgrade.test(level, testPos, state)
                if (resultPos != null) {
                    upgrade.place(level, worldgenRandom, testPos, resultPos, biome)
                    break
                }
            }
        }
    }
}

data class UpgradeSet(
    val decorationUpgrades: Set<DecorationUpgrade>,
    val featureUpgrades: Set<ResourceKey<Feature>>
)

data class GeneratorConfig(
    val biomeSource: BiomeSource,
    val generationSettingsGetter: (Holder<Biome>) -> BiomeGenerationSettings,
    val featuresPerStep: Supplier<List<StepFeatureData>>
) {
    companion object {
        fun of(level: ServerLevel): GeneratorConfig {
            val biomeSource = (level.chunkSource.chunkMap as ChunkMapAccessor).worldGenContext.generator.biomeSource
            val generationSettingsGetter = { holder: Holder<Biome> -> holder.value().generationSettings }
            val featuresPerStep = Suppliers.memoize {
                FeatureSorter.buildFeaturesPerStep(
                    biomeSource.possibleBiomes().toList(),
                    { holder: Holder<Biome> -> generationSettingsGetter(holder).features() },
                    true
                )
            }
            return GeneratorConfig(biomeSource, generationSettingsGetter, featuresPerStep)
        }
    }
}

private fun createStructures(
    registryAccess: RegistryAccess,
    state: ChunkGeneratorStructureState,
    structureManager: StructureManager,
    centerChunk: ChunkAccess,
    structureTemplateManager: StructureTemplateManager,
    level: ServerLevel,
) {
    val sourceChunkPos = centerChunk.pos
    val randomState = state.randomState()
    val climateSampler = randomState.createClimateSampler(SamplerContext.builder().enableCaches().build())
    state.possibleStructureSets().forEach { set: Holder<StructureSet> ->
        val featurePlacement = set.value().placement()
        val structures = set.value().structures()
        
        if (featurePlacement.isStructureChunk(state, sourceChunkPos.x(), sourceChunkPos.z())) {
            if (structures.size == 1) {
                tryGenerateStructure(
					selected = structures.first(),
					structureManager = structureManager,
					registryAccess = registryAccess,
					randomState = randomState,
					structureTemplateManager = structureTemplateManager,
					seed = state.levelSeed,
					centerChunk = centerChunk,
					sourceChunkPos = sourceChunkPos,
					level = level,
                    climateSampler = climateSampler,
                )
            } else {
                val options = ArrayList<StructureSelectionEntry>(structures.size)
                options.addAll(structures)
                val random = WorldgenRandom(LegacyRandomSource(0L))
                random.setLargeFeatureSeed(state.levelSeed, sourceChunkPos.x(), sourceChunkPos.z())
                var total = 0
                
                for (option in options) {
                    total += option.weight()
                }
                
                while (options.isNotEmpty()) {
                    var choice = random.nextInt(total)
                    var index = 0
                    
                    for (option in options) {
                        choice -= option.weight()
                        if (choice < 0) {
                            break
                        }
                        
                        index++
                    }
                    
                    val selected = options[index]
                    val isValidPlacement = tryGenerateStructure(
                        selected = selected,
                        structureManager = structureManager,
                        registryAccess = registryAccess,
                        randomState = randomState,
                        structureTemplateManager = structureTemplateManager,
                        seed = state.levelSeed,
                        centerChunk = centerChunk,
                        sourceChunkPos = sourceChunkPos,
                        level = level,
                        climateSampler = climateSampler,
                    )
                    if (isValidPlacement) {
                        return@forEach
                    }
                    
                    options.removeAt(index)
                    total -= selected.weight()
                }
            }
        }
    }
}

private fun tryGenerateStructure(
    selected: StructureSelectionEntry,
    structureManager: StructureManager,
    registryAccess: RegistryAccess,
    randomState: RandomState,
    structureTemplateManager: StructureTemplateManager,
    seed: Long,
    centerChunk: ChunkAccess,
    sourceChunkPos: ChunkPos,
    level: ServerLevel,
    climateSampler: Climate.Sampler,
): Boolean {
    val structure = selected.structure().value()
    val references = ChunkGeneratorAccessor.invokeFetchReferences(structureManager, centerChunk, structure)
    val biomeAllowedForStructure: HolderSet<Biome> = structure.biomes()
    val biomePredicate = { value: Holder<Biome> -> biomeAllowedForStructure.contains(value) }
    val start = structure.generate(
        selected.structure(),
        level.dimension(),
        registryAccess,
        level.chunkSource.generator,
        level.chunkSource.generator.biomeSource,
        climateSampler,
        randomState,
        structureTemplateManager,
        seed,
        sourceChunkPos,
        references,
        centerChunk,
        biomePredicate,
    )
    if (start.isValid) {
        structureManager.setStartForStructure(structure, start, centerChunk)
        return true
    } else {
        return false
    }
}

private fun placeFeatures(
    newFeatures: Set<ResourceKey<Feature>>,
    newStructures: Set<ResourceKey<Structure>>,
    chunk: LevelChunk,
    level: ServerLevel,
    biomes: Set<Holder<Biome>>,
    generatorConfig: GeneratorConfig,
    worldgenRandom: WorldgenRandom,
) {
    val centerPos = chunk.pos
    val sectionPos = SectionPos.of(chunk.pos, level.minSectionY)
    val origin = sectionPos.origin()
    val featureRegistry = level.registryAccess().lookupOrThrow(Registries.PLACED_FEATURE)
    val featureList = generatorConfig.featuresPerStep.get()
    val featureStepCount = featureList.size
    val decorationSeed = worldgenRandom.setDecorationSeed(level.seed, origin.x, origin.z)
    val structuresRegistry = level.registryAccess().lookupOrThrow(Registries.STRUCTURE)
    val structuresByStep: Map<Int, List<Structure>> = structuresRegistry.entrySet()
        .filter { it.key in newStructures }
        .map { it.value }
        .groupBy { it.step().ordinal }
    val placer = FeaturePlacer(level, level.chunkSource.generator)
    val generationSteps = max(GenerationStep.Decoration.entries.size, featureStepCount)
    val structureManager = level.structureManager()
    
    for (stepIndex in 0..< generationSteps) {
        var index = 0
        if (structureManager.shouldGenerateStructures() && newStructures.isNotEmpty()) {
            for (structure in structuresByStep.getOrDefault(stepIndex, mutableListOf())) {
                worldgenRandom.setFeatureSeed(decorationSeed, index, stepIndex)
                val currentlyGenerating = {
                    structuresRegistry.getResourceKey(structure)
                        .map { it.toString() }
                        .orElseGet { structure.toString() }
                }
                
                try {
                    level.setCurrentlyGenerating(currentlyGenerating)
                    structureManager.startsForStructure(centerPos.x, centerPos.z, structure)
                        .forEach { start ->
                            start.placeInChunk(
                                level,
                                structureManager,
                                level.chunkSource.generator,
                                worldgenRandom,
                                ChunkGeneratorAccessor.invokeGetWritableArea(chunk),
                                centerPos,
                            )
                        }
                } catch (e: Exception) {
                    val report = CrashReport.forThrowable(e, "Feature placement")
                    report.addCategory("Feature").setDetail("Description", currentlyGenerating)
                    throw ReportedException(report)
                }
                index++
            }
        }
        
        if (stepIndex < featureStepCount && newFeatures.isNotEmpty()) {
            val possibleFeaturesThisStep: IntSet = IntArraySet()
            
            for (biome in biomes) {
                val featuresInBiome = generatorConfig.generationSettingsGetter(biome).features()
                if (stepIndex < featuresInBiome.size) {
                    val featuresInBiomeThisStep = featuresInBiome[stepIndex]
                    val stepFeatureData = featureList[stepIndex]
                    featuresInBiomeThisStep.stream()
                        .map { it.value() }
                        .forEach { possibleFeaturesThisStep.add(stepFeatureData.indexMapping().applyAsInt(it)) }
                }
            }
            
            val numberOfFeaturesInStep = possibleFeaturesThisStep.size
            val indexArray = possibleFeaturesThisStep.toIntArray()
            Arrays.sort(indexArray)
            val stepFeatureData = featureList[stepIndex]
            
            for (featureIndex in 0..< numberOfFeaturesInStep) {
                val globalIndexOfFeature = indexArray[featureIndex]
                val feature = stepFeatureData.features()[globalIndexOfFeature]
                if (newFeatures.none(feature.feature::`is`)) {
                    continue
                }
                val currentlyGenerating = {
                    featureRegistry.getResourceKey(feature)
                        .map { it.toString() }
                        .orElseGet { feature.toString() }
                }
                worldgenRandom.setFeatureSeed(decorationSeed, globalIndexOfFeature, stepIndex)
                
                try {
                    level.setCurrentlyGenerating(currentlyGenerating)
                    placer.placeWithBiomeCheck(feature, worldgenRandom, origin)
                } catch (e: Exception) {
                    val crashReport = CrashReport.forThrowable(e, "Feature placement")
                    crashReport.addCategory("Feature").setDetail("Description", currentlyGenerating)
                    throw ReportedException(crashReport)
                }
            }
        }
    }
    
    level.setCurrentlyGenerating(null)
}
