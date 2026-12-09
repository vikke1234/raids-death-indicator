package com.example.events;

import com.example.enemydata.Enemy;
import lombok.Value;

/**
 * Posted on the client {@link net.runelite.client.eventbus.EventBus} when a
 * tracked enemy's health reaches 0. Local only: not sent to party members.
 */
@Value
public class NpcDied
{
    Enemy enemy;
}
