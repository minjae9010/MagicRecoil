package dev.magicrecoil.integration;

import org.bukkit.entity.Player;

public final class MovementInput {
    private MovementInput() {}

    public static boolean isMoving(Player player) {
        var input = player.getCurrentInput();
        return input != null && (input.isForward() != input.isBackward() || input.isLeft() != input.isRight());
    }
}
