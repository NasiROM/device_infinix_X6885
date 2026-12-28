/*
 * SPDX-FileCopyrightText: 2026 Silly_p48m
 * SPDX-License-Identifier: Apache-2.0
 */

package com.infinix.x6885.parts;

import android.service.quicksettings.Tile;
import android.service.quicksettings.TileService;

public class ChargingSpeedTileService extends TileService {

    @Override
    public void onStartListening() {
        super.onStartListening();
        updateTile(ChargerNodes.readSpeedMode(this));
    }

    @Override
    public void onClick() {
        super.onClick();
        if (getQsTile() == null) {
            return;
        }
        String current = ChargerNodes.readSpeedMode(this);
        String next = ChargerNodes.nextSpeedMode(current);
        if (ChargerNodes.writeSpeedMode(next)) {
            ChargerNodes.saveSpeedMode(this, next);
            updateTile(next);
        }
    }

    private void updateTile(String mode) {
        Tile tile = getQsTile();
        if (tile == null) {
            return;
        }
        boolean isOverride = !ChargerNodes.SPEED_SMART.equals(mode);
        tile.setState(isOverride ? Tile.STATE_ACTIVE : Tile.STATE_INACTIVE);
        tile.setLabel(getString(R.string.charging_speed_title));
        tile.setSubtitle(getString(ChargerNodes.getSpeedLabelRes(mode)));
        tile.updateTile();
    }
}
