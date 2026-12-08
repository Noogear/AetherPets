package com.aether.pets.api.appearance;

import com.aether.packet.MetadataContainer;

import com.github.retrooper.packetevents.protocol.entity.type.EntityType;

/**
 * Composable metadata trait applied onto a pet's {@link MetadataContainer}.
 */
public interface MetadataTrait {

    String id();

    void apply(MetadataContainer writer, EntityType entityType);
}
