package com.acg.carpet.mixins;

import com.acg.carpet.util.ACGViewTracker;
import org.spongepowered.asm.mixin.Mixin;

@Mixin(targets = "net.minecraft.server.level.DistanceManager$PlayerTicketTracker")
public abstract class PlayerTicketTrackerMixin implements ACGViewTracker {}
