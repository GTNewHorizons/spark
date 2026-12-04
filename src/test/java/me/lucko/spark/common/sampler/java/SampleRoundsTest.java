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

package me.lucko.spark.common.sampler.java;

import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;

public class SampleRoundsTest {

    @Test
    public void allInOnlyOnceTheRoundsBeforeAreIn() { // a stalled round holds back those after it
        List<Long> allIn = new ArrayList<>();
        SampleRounds rounds = new SampleRounds(allIn::add);
        SampleRounds.Round first = rounds.taken(10);
        SampleRounds.Round second = rounds.taken(20);
        SampleRounds.Round third = rounds.taken(30);
        second.inserted();
        third.inserted();
        assertEquals(Arrays.asList(), allIn);
        first.inserted();
        assertEquals(Arrays.asList(30L), allIn);
        rounds.taken(40).inserted();
        assertEquals(Arrays.asList(30L, 40L), allIn);
    }
}
