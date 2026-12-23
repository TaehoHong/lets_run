ALTER TABLE user_configuration
    ADD COLUMN weekly_goal_type VARCHAR(16) CHARACTER SET ascii COLLATE ascii_bin NULL
        COMMENT '주간 목표 종류: DAYS|DISTANCE, NULL: 미설정',
    ADD COLUMN weekly_goal_value INT UNSIGNED NULL
        COMMENT '주간 목표 값. DAYS: 일수, DISTANCE: 미터',
    ADD CONSTRAINT ck__user_configuration__weekly_goal CHECK (
        (weekly_goal_type IS NULL AND weekly_goal_value IS NULL)
        OR (weekly_goal_type IS NOT NULL AND weekly_goal_value IS NOT NULL
            AND ((weekly_goal_type = 'DAYS' AND weekly_goal_value BETWEEN 1 AND 7)
                OR (weekly_goal_type = 'DISTANCE' AND weekly_goal_value BETWEEN 100 AND 999900)))
    );
