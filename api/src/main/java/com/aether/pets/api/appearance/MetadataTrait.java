package com.aether.pets.api.appearance;

import com.aether.packet.MetadataWriter;

import com.github.retrooper.packetevents.protocol.entity.type.EntityType;

/**
 * Composable metadata trait applied onto a pet's {@link MetadataWriter}.
 */
public interface MetadataTrait {

    String id();

    void apply(MetadataWriter writer, EntityType entityType);
}
