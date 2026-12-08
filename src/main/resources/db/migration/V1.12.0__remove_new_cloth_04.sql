DELETE FROM item
WHERE name IN ('New_Cloth_04', 'New_Cloth_4')
  AND item_type_id IN (SELECT id FROM item_type WHERE name = 'CLOTH');
