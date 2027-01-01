UPDATE users SET banner_default = CASE banner_default
  WHEN 'banner.avif' THEN 'faces'
  WHEN 'banner2.avif' THEN 'cats'
  WHEN 'banner3.avif' THEN 'glowing-hat'
  ELSE 'faces' END;
ALTER TABLE users ALTER COLUMN banner_default SET DEFAULT 'faces';
