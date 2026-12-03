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

import gregtech.api.interfaces.metatileentity.IMetaTileEntity;
import gregtech.api.interfaces.tileentity.IGregTechTileEntity;

import java.util.Map;

/**
 * GTNH: GregTech machines and pipes all share a few tile entity classes; tell them apart by their meta tile entity.
 * Only loaded when GregTech is.
 */
final class Forge1710GregTechTypes {

    private Forge1710GregTechTypes() {
    }

    /** "gregtech:multimachine.blastfurnace", or null if it isn't a GregTech tile entity with a meta tile entity. */
    static String name(Object tileEntity, Map<Integer, String> cache) {
        if (!(tileEntity instanceof IGregTechTileEntity)) {
            return null;
        }
        IGregTechTileEntity gt = (IGregTechTileEntity) tileEntity;
        int id = gt.getMetaTileID();
        String name = cache.get(id);
        if (name == null) {
            IMetaTileEntity meta = gt.getMetaTileEntity();
            if (id == 0 || meta == null || meta.getMetaName() == null) {
                return null;
            }
            name = "gregtech:" + meta.getMetaName();
            cache.put(id, name);
        }
        return name;
    }
}
