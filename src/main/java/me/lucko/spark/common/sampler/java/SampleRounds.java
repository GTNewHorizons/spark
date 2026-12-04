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

import java.util.ArrayDeque;
import java.util.Deque;
import java.util.function.LongConsumer;

/**
 * GTNH: the sampler's rounds, inserted by a pool that can finish them out of order: says when every round taken up to
 * a time is in, so the slow ticks that ended by then have all their samples.
 */
final class SampleRounds {
    private final Deque<Round> rounds = new ArrayDeque<>(); // being inserted, in the order they were taken
    private final LongConsumer allIn; // told the time of the last round in, once those before it are too

    SampleRounds(LongConsumer allIn) {
        this.allIn = allIn;
    }

    /** @param nanos when it was taken, {@link System#nanoTime()}; after the round before */
    Round taken(long nanos) {
        Round round = new Round(nanos);
        synchronized (this.rounds) {
            this.rounds.add(round);
        }
        return round;
    }

    final class Round {
        private final long nanos;
        private boolean inserted; // guarded by rounds

        private Round(long nanos) {
            this.nanos = nanos;
        }

        void inserted() {
            long until = 0;
            boolean done = false;
            synchronized (SampleRounds.this.rounds) {
                this.inserted = true;
                while (!SampleRounds.this.rounds.isEmpty() && SampleRounds.this.rounds.peekFirst().inserted) {
                    until = SampleRounds.this.rounds.pollFirst().nanos;
                    done = true;
                }
            }
            if (done) {
                SampleRounds.this.allIn.accept(until);
            }
        }
    }
}
