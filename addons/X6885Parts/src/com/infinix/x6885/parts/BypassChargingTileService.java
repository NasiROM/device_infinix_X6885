/*
 * SPDX-FileCopyrightText: 2026 Silly_p48m
 * SPDX-License-Identifier: Apache-2.0
 */

package com.infinix.x6885.parts;

import android.service.quicksettings.Tile;
import android.service.quicksettings.TileService;

public class BypassChargingTileService extends TileService {

    @Override
    public void onStartListening() {
        super.onStartListening();
        boolean enabled = ChargerNodes.readBypassEnabled(this);
        ChargerNodes.saveBypassEnabled(this, enabled);
        updateTile(enabled);
    }

    @Override
    public void onClick() {
        super.onClick();
        if (getQsTile() == null) {
            return;
        }
        boolean next = !ChargerNodes.readBypassEnabled(this);
        if (ChargerNodes.writeBypassEnabled(next)) {
            ChargerNodes.saveBypassEnabled(this, next);
            updateTile(next);
        }
    }

    private void updateTile(boolean enabled) {
        Tile tile = getQsTile();
        if (tile == null) {
            return;
        }
        tile.setState(enabled ? Tile.STATE_ACTIVE : Tile.STATE_INACTIVE);
        tile.setLabel(getString(R.string.bypass_charging_title));
        tile.setSubtitle(getString(enabled ? R.string.state_on : R.string.state_off));
        tile.updateTile();
    }
}
