-- Run in one MariaDB session after all schedulers write outfits for new bots.
-- Compare updated_bots to the preview count and check that remaining_bots is 0 before COMMIT.
-- ROLLBACK if either check fails.
SET @bot_avatar_cutoff = UTC_TIMESTAMP();

START TRANSACTION;

UPDATE league_participant AS p
JOIN league_session AS s ON s.id = p.session_id
JOIN (
    SELECT participant_id,
           MAX(CASE WHEN item_type_id = 1 THEN item_id END) AS hair_id,
           MAX(CASE WHEN item_type_id = 2 THEN item_id END) AS top_id,
           MAX(CASE WHEN item_type_id = 3 THEN item_id END) AS bottom_id,
           MAX(CASE WHEN item_type_id = 4 THEN item_id END) AS shoe_id
    FROM (
        SELECT bot.id AS participant_id, i.item_type_id, i.id AS item_id,
               ROW_NUMBER() OVER (
                   PARTITION BY bot.id, i.item_type_id
                   ORDER BY CRC32(CONCAT(bot.id, ':', i.id)), i.id
               ) AS pick_order
        FROM league_participant AS bot
        JOIN league_session AS active_session ON active_session.id = bot.session_id
        JOIN item AS i ON i.is_active = 1 AND i.item_type_id IN (1, 2, 3, 4)
        WHERE bot.is_bot = 1
          AND bot.bot_avatar IS NULL
          AND active_session.state = 'ACTIVE'
          AND active_session.is_active = 1
          AND @bot_avatar_cutoff BETWEEN active_session.start_datetime
                                     AND active_session.end_datetime
    ) AS ranked
    WHERE pick_order = 1
    GROUP BY participant_id
    HAVING COUNT(CASE WHEN item_type_id IN (1, 2, 3) THEN 1 END) = 3
) AS picked ON picked.participant_id = p.id
SET p.bot_avatar = JSON_OBJECT(
    'hairItemId', picked.hair_id,
    'topItemId', picked.top_id,
    'bottomItemId', picked.bottom_id,
    'shoeItemId', picked.shoe_id,
    'hairColor', ELT(
        1 + MOD(CRC32(CONCAT('hair:', p.id)), 7),
        '#000000', '#8B4513', '#FFD700', '#DC143C',
        '#4169E1', '#9370DB', '#FFFFFF'
    )
)
WHERE p.is_bot = 1
  AND p.bot_avatar IS NULL
  AND s.state = 'ACTIVE'
  AND s.is_active = 1
  AND @bot_avatar_cutoff BETWEEN s.start_datetime AND s.end_datetime;

SELECT ROW_COUNT() AS updated_bots;

SELECT COUNT(*) AS remaining_bots
FROM league_participant AS p
JOIN league_session AS s ON s.id = p.session_id
WHERE p.is_bot = 1
  AND p.bot_avatar IS NULL
  AND s.state = 'ACTIVE'
  AND s.is_active = 1
  AND @bot_avatar_cutoff BETWEEN s.start_datetime AND s.end_datetime;
