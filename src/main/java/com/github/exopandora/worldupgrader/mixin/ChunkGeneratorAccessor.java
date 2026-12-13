package com.github.exopandora.worldupgrader.mixin;

import net.minecraft.world.level.StructureManager;
import net.minecraft.world.level.chunk.ChunkAccess;
import net.minecraft.world.level.chunk.ChunkGenerator;
import net.minecraft.world.level.levelgen.structure.BoundingBox;
import net.minecraft.world.level.levelgen.structure.Structure;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.gen.Invoker;

@Mixin(ChunkGenerator.class)
public interface ChunkGeneratorAccessor {
	@Invoker
	static BoundingBox invokeGetWritableArea(ChunkAccess chunkAccess) {
		throw new AssertionError();
	}
	
	@Invoker
	static int invokeFetchReferences(
		final StructureManager structureManager,
		final ChunkAccess centerChunk,
		final Structure structure
	) {
		throw new AssertionError();
	}
}
