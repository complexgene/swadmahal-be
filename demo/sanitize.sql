-- Runs on swadmahal_demo after the real restaurant's settings are copied in:
-- strips anything that identifies Swadmahal or reaches real people, and turns
-- off everything that would send messages or take payments.

UPDATE menu_config SET
  partner_pin = '1234',
  partner_fcm_token = NULL,
  notifications_paused_until = NULL,
  support_phone = '9000000000',
  announcement_enabled = 1,
  announcement_text = 'Welcome to Demo Restaurant! Every order, customer and rupee here is made up.',
  online_payment_enabled = 0,
  meal_nudges_enabled = 0,
  closing_reminder_enabled = 0,
  outlet_mode = 'AUTO';

UPDATE outlets SET
  name = CASE id WHEN 'swadmahal' THEN 'Demo Kitchen'
                 WHEN 'yum-veg' THEN 'Green Leaf Veg'
                 WHEN 'oye-tandoors' THEN 'Tandoor Nights'
                 ELSE CONCAT('Demo ', id) END,
  tagline = CASE id WHEN 'swadmahal' THEN 'Bengali, Chinese & Mughlai'
                    WHEN 'yum-veg' THEN 'Pure veg thalis and snacks'
                    WHEN 'oye-tandoors' THEN 'Kebabs, tandoor & rolls'
                    ELSE tagline END,
  logo = NULL,
  active = 1,
  fssai_license = '10000000000000',
  legal_name = 'Demo Foods Pvt. Ltd.',
  legal_address = '1, Demo Road, Demo Town, West Bengal 712410';

-- No AI service in the demo (it reads the real database).
UPDATE promo_engine_config SET enabled = 0;
