/*
 * This file is part of spark.
 *
 *  Copyright (c) lucko (Luck) <luck@lucko.me>
 *  Copyright (c) contributors
 *
 *  This program is free software: you can redistribute it and/or modify
 *  it under the terms of the GNU General Public License as published by
 *  the Free Software Foundation, either version 3 of the License, or
 *  (at your option) any later version.
 *
 *  This program is distributed in the hope that it will be useful,
 *  but WITHOUT ANY WARRANTY; without even the implied warranty of
 *  MERCHANTABILITY or FITNESS FOR A PARTICULAR PURPOSE.  See the
 *  GNU General Public License for more details.
 *
 *  You should have received a copy of the GNU General Public License
 *  along with this program.  If not, see <http://www.gnu.org/licenses/>.
 */

package me.lucko.spark.forge;

import cpw.mods.fml.relauncher.Side;
import cpw.mods.fml.relauncher.SideOnly;
import me.lucko.spark.common.command.sender.AbstractCommandSender;
import net.kyori.adventure.text.Component;
import net.minecraft.client.Minecraft;
import net.minecraft.client.entity.EntityClientPlayerMP;
import net.minecraft.util.IChatComponent;

import java.util.UUID;

/**
 * The client's only command sender. It is tied to the game rather than the player entity, which is null in the
 * main menu and replaced on every world change: a timed profile that ends after leaving the world still reports
 * its result (to the chat history and the log, as a [CHAT] line).
 *
 * <p>Call {@link #sendMessage} on the client thread.</p>
 */
@SideOnly(Side.CLIENT)
public class Forge1710ClientCommandSender extends AbstractCommandSender<Minecraft> {

    public Forge1710ClientCommandSender(Minecraft minecraft) {
        super(minecraft);
    }

    @Override
    public String getName() {
        EntityClientPlayerMP player = super.delegate.thePlayer;
        return player != null ? player.getGameProfile().getName() : super.delegate.getSession().getUsername();
    }

    @Override
    public UUID getUniqueId() {
        EntityClientPlayerMP player = super.delegate.thePlayer;
        return player != null ? player.getUniqueID() : super.delegate.getSession().func_148256_e().getId();
    }

    @Override
    public void sendMessage(Component message) {
        for (IChatComponent line : Forge1710CommandSender.toChatLines(message)) {
            super.delegate.ingameGUI.getChatGUI().printChatMessage(line);
        }
    }

    @Override
    public boolean hasPermission(String permission) {
        return true;
    }
}
