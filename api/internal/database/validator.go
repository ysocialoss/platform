package database

import (
	"crypto/sha256"
	"encoding/hex"
	"io/fs"
	"log"
)

// To generate all checksums quickly, run the script "scripts/generate_checksums_for_sql_migrations.sh" from the project root
var appliedChecksums = map[string]string{
	"0000_outgoing_dreadnoughts.sql":         "310ac6ab1607956bf6d37c57257b7a218ec3003bef022f6ef1508ce0225da551",
	"0001_short_gressill.sql":                "8022aae179bd67c3166d70f0c73084b111c485797fa5e0bc64e2fc7c4e2d9c29",
	"0002_remove_legacy_auth.sql":            "aec1238087ded8fa2eb9e983855d75ca2549c8c66d059cdd758a6eadf13a177a",
	"0003_silly_black_widow.sql":             "be86e5487d9dcc5366d79e660a5db30da91dc869d93757d190530c5ffeb199d4",
	"0004_flippant_crusher_hogan.sql":        "122cbe850ed08faa844759336cf2440cbcf8bfb4b0b876813305c8d3869180d1",
	"0005_happy_thunderbolt_ross.sql":        "b510fa72c9c049dffa4dd4c4b6cd1ed38f31bf6f99b7bc57ee126917fa510902",
	"0006_awesome_cardiac.sql":               "cb45c149b47696641a76dc0f7e16d96cc4107f0aee63198bc95ca5c4ebbc47c3",
	"0007_silent_rocket_raccoon.sql":         "e307089fb4e07302b3bf692906f1bdbe79ee7b43cd4cbabdf33c9e047feab210",
	"0008_sturdy_gladiator.sql":              "91c45531c836025eebed89bb51843ceda102906ff7765fd0bc0723a5e60f10b5",
	"0009_married_vargas.sql":                "9430718246fd7491d7ef363ec887fb55e0b1322af7475cf9526837a8a4ac6ab4",
	"0010_slow_expediter.sql":                "cda63d38d5d7ef6a0cf1840f9b114a7a17e3d2e89aed8160c679c7ea35b5f39e",
	"0011_panoramic_misty_knight.sql":        "1e0cb70a1d5b1d998302032bd358de17c8afac50edb2a9981ec016efeb687916",
	"0012_stormy_gressill.sql":               "e2eff58d85eb68bf63b45e50cdefb16bbb8017fb4b9be9dca0e84523e9d40b21",
	"0013_steady_screwball.sql":              "dc0201cdc3266924f3eb040d5cd57f7d4a5380bd0aa77258780eaf046225d9ca",
	"0014_rainy_kabuki.sql":                  "d9ec20911ec862bcd39f627294719fe5f12f6d51329d22ce5582dcbf6ff6d4b7",
	"0015_melted_wolverine.sql":              "3319ccc61aedcf18f47c7ecb9e262964649e20d00cc4b875b1754ff0d7287c95",
	"0016_cooing_speedball.sql":              "3f09163c3d902a1e9504100c449df50cfe05a88e17dcc36e6735389b7533f04e",
	"0017_post_mentions.sql":                 "02ce3f3ea0c96fc9c37b11fd0d8b19681dff8c3228e304290cd7e7f4bdac8747",
	"0018_mention_notification.sql":          "35288a4b6d69c58e7b451da8ab31cfecd9f7cc8f677e23ed8055e6b15b7ea632",
	"0019_post_topics.sql":                   "14e85bb0091b4f36f30d8e5250db07f590183eed1a2c4b61e2634793a8e14171",
	"0020_reply_topics.sql":                  "b2a39cdcfde8cba92fdca1563f330f96a57e89f1dd4e00c6207000a943d2e798",
	"0021_post_gifs.sql":                     "a0ca8b013c308205ac51bd561418a2ebd2bed8985199955e4e6f51f1380a681c",
	"0022_post_polls.sql":                    "397cd8e82942dac8cb7f60a97c9cc8ae61585745b8f17ea4656288563f53560f",
	"0023_reposts_and_quotes.sql":            "185c403c50d05124831d71685d2baddd70e19308d9177cb424ca783b563605ef",
	"0024_avatar_history.sql":                "4d42fe757c4cc502b90684a05beca085111c9be6321f7a23b7d1e11c2bfe57a4",
	"0025_post_voice.sql":                    "6f6d183942529a8501011c39415ea969ff296df354e51b76714a67981702da03",
	"0026_voice_draft_expiry.sql":            "d9451073d1b65c754be0639bfda9f8c452cc66941654cb2bb393f6640ad82b1c",
	"0027_voice_jobs.sql":                    "fb55080e0188c341e20d23bc222db61b4d5deb5a9632a95557532639f7641138",
	"0028_admin_roles.sql":                   "fed19ff3c86fcff57e96e35f2afd85f2204a551f23b6e4b82dc434715dab4e38",
	"0029_whz_admin.sql":                     "df2398ea975a7fe30858e3ef00785f9a13566c90b252a5064ed8a37a8bf6a3de",
	"0030_admin_avatar_visibility.sql":       "63501120900df141f9722ce9669340155272408bf0830d66df7c4bc9c9bb37f6",
	"0031_preserve_user_handles.sql":         "62b23ccb5d45b743ccb84c2dbe72eeab0cb7e3e0c8dcf447e92752ffdab2af31",
	"0032_moderation_activity.sql":           "5015237c886aa8aa4d3d8cc77090214bc30c3328e65880fd30d76be885e43edf",
	"0033_post_flagged_at.sql":               "3df2e43b870f0f705668d8eca1a90b8b36ed2667535313513933ee14e3f3ee44",
	"0034_user_approval.sql":                 "aa5e0ac760fd5188d017aaa191694549cf687369c6e0bddda4d02237d07dee2a",
	"0035_account_bans.sql":                  "e6501aebd183b2ecdabc01528e09b48905b388490abc7ede649d853c5e0b1cd8",
	"0036_account_ban_reason.sql":            "04d737da194465637a4d8e6958cc9d44e97f168f0fa120c98a3aa520b840ba2c",
	"0037_identity_session_version.sql":      "3922432d3696f5f71d473b478856a44ec144bf67c32aca8e301a80a1f7c2e264",
	"0038_profile_badges.sql":                "10e99d4847a6de49aef1df5acc9263896f01f58950ad3812b45fbbd544bdb66b",
	"0039_post_search.sql":                   "774bda7c6bacc25cee462a441635b9c669ab81acec768b19d84fa2f0657b1af8",
	"0040_profile_pronouns.sql":              "b588b757e522a72a392d6a88c846a2e22e4195b2f536268df9332638fd5ad37a",
	"0041_github_connections.sql":            "fe5bf14a03df6a9909e00a9ed28fadd0d4579f06d5f22c9555a2a9535514ebd3",
	"0042_github_contribution_jobs.sql":      "dad01f4073640e20aed58b74986c11639e97b4774fac206f658cc8ae48d90bfa",
	"0043_encrypted_dms.sql":                 "01d10f8725b86c9f42da6cdad656d2d86bf4e155bc49fbec85b5dc0a3b7ae695",
	"0044_dm_invite_notifications.sql":       "bfffb126cfa03e4e75044cb8f98ddb352fa4d5fc59c112ab735d9962543cf04c",
	"0045_hide_notification_content.sql":     "53d0b482da62a474c14fdc72c3650ed046a6467d535add220b1bec36e2447966",
	"0046_dm_identity_recovery.sql":          "9bdea0111c1211df0e2e5a05ead31449374a37d0e8b105668779c96061e8b698",
	"0047_dm_requests_reactions.sql":         "638971a3978629b63f1856c387b5ca2e1789d70d1d05e29593bda4b1203f5cb8",
	"0048_dm_polls_attachments.sql":          "c733aaefb14d09f263c7a3c50f8b62c8bac6f5fc8cb07fe39807ef11e5a3bcea",
	"0049_dm_opt_out.sql":                    "7efd531e73eb5d0c1a037f8924cbd8bae17980435353e9de246df7338ed11dd4",
	"0050_post_images.sql":                   "b7112263780c15c0dbb46d18e72f4a5b2ba6f70f65a28b9a281cb34c9cc1516f",
	"0051_post_image_flags.sql":              "46135ca272ade684247d6560e8ccf595a3246f26a357ccb6e4a4ba77c371c9be",
	"0052_post_image_flag_storage.sql":       "7f11be2d34a16bf7108c9db3dae0f288faeb52409b92de51b7d381480cac7e41",
	"0053_reports.sql":                       "1725d202e52e35757aa10dd22c8850ad79173daa4dbb4b79a0ba6237a1944232",
	"0054_user_blocks.sql":                   "d580aac6e490c1f3f2e26f9875e5d15e83f20ac97ecc49be4fc3269cf0ee36fc",
	"0055_connections.sql":                   "d2486ecc856a483cbd7a332befade4b139d45008ddcf18f6f75236a20a33e302",
	"0056_saves_pins_domains.sql":            "1527471ffb76bd83abc90a0a910d7c938b39d0fb809070292150f9030e7eb07a",
	"0057_desktop_navigation.sql":            "333f5263dd8952a94024b9d90a2fef8f97699a62d9d4eca1c4eb66aac0fa7830",
	"0058_navigation.sql":                    "4e00f4a4228a2fc12bff30da282570be6c88b0794207804f1a9d0c99f860347c",
	"0059_notification_preferences.sql":      "87f0c696ce3245828b7ecf4175551f538c71b434fd4911b5b3c757830654fb27",
	"0060_post_visibility.sql":               "f5250816e4f228d4de67fea47060c8b14c3c520f37d24c3d14f7e681a1c53d04",
	"0061_moderation_activity_filters.sql":   "dca115d0c5fd14b06466b230d9eac714b3be538ae99b66cae666436910e0d061",
	"0062_connection_visibility.sql":         "09da5737aeb790cd6ca88a3f71cf293dae8b8de77d8cbaddb732b105d4938bb2",
	"0063_paints.sql":                        "b0327ddabc4b9296b680f4dfab73f6308b251feae77fde31b351387ed0a9352f",
	"0064_seed_paints.sql":                   "32fefce9419012a88ee3db86218ed70ac6c75e880410d42042d4f2aeaad4bfe2",
	"0065_disable_name_paints.sql":           "f3edcf7b4a36a096e9fcfea61e245f3fa6dd12619712cf0b2f2f7b5a364a2dd7",
	"0066_seed_pride_paints.sql":             "a354edebea5b12e103cc2d753163c7e8883193ef0a628526bf5a51f3627f9582",
	"0067_disable_name_paint_animations.sql": "a45732545769f114cd96e41f37deaa890b5ab136f82180a2f6faaf47149fb306",
	"0068_changelog.sql":                     "96a2e61837028c52ff86ba011c7269be6b59bcfb7a5ad2241b634fa8d52e1554",
	"0069_post_images_r2.sql":                "cc44b5f64ce92290d113a6f305cbb2a5128fde3e6c80a9c7bf26c2d02bd3cf2c",
	"0070_dm_attachments_r2.sql":             "93d67d86e8a75b430a8b590e1af6cd671fb29a60f216666aab6bdb727e932fc0",
	"0071_dm_attachments_drop_legacy.sql":    "1556ed656a09c2159d4131ff4d850ef624387baa677d70958081ac601d8bffc3",
	"0072_advent_calendar.sql":               "b406c3ff8fa20d200cb76001b429b52d378108e75498c41d336e206591526c62",
	"0073_advent_rewards.sql":                "2991911b53d65168fdfd9424ce3696ffe3662bfb5d6b941b3bff245871018683",
	"0074_feed_events.sql":                   "423a2126555140462942f2f108f920aef92be3d5716f6a8a228725fb4db02363",
	"0075_compliance.sql":                    "7f1bd385827350807bc86a7f7558594cada17154c6c86aed8698ed1cac19d648",
	"0076_report_ai_generated.sql":           "d30baba720648e07f485f5c7540d4736dde85247d391a913012a9adf5bd40779",
	"0077_contact_messages.sql":              "27698ed6c8376af4cf356c6b7e465d0a2ec997aa6641b449897e54928065ec11",
	"0078_advent_snow_on_door_one.sql":       "9fddd2532039e43faf079c98baf669e965f6a15ca421a02f8c7b42ab3f3da791",
	"0079_advent_eve_star.sql":               "ed03fe34cdd8b3ec3c9fe6ba0a4769433579467823df75f93fa4b7f2b45fada1",
	"0080_user_hat_side.sql":                 "36a7036d73905b2f6359cddc909ef5ca5c8eee0c58a7836e79e16312e2b50626",
	"0081_group_dms.sql":                     "bd010de0c86a6d7b4d9cb854c685e86410a396679e3cbbc329b97a5216649f1d",
	"0082_dm_owners.sql":                     "958e880e0e53df0e7df9d64dc5dd3423a2fa702da591e5f1f95b216d9e94ea43",
	"0083_cns_webhooks.sql":                  "21f0710aebcd45e043624f90923e5378acbee01dff644e6fe7688690df20ce12",
	"0084_post_drafts.sql":                   "d7e2beee14083d48a9838c0b748e662803be6c0926d1fcdf8bf0e3f77554dcd1",
	"0085_profile_badge_keys.sql":            "f33fd257f02ec42dec49434b419e02fbadbc9d05bf350c9634c903f4cdd21cec",
	"0086_post_image_metadata.sql":           "e02ba43f69ee18f60539e9227a3311eb7a360346def8c319e87de5b6757ecf43",
	"0087_invites.sql":                       "ec4d07ed34034688f75d0d93f15402b2aba404351bd93f5c7e10dd8738b58147",
	"0088_dm_device_kind.sql":                "812c9701dc38eb00017ef80e92a607cca4548f6121cd61b64ae945a306da09a8",
	"0089_dm_device_recovery.sql":            "9ed8dd341c239783c3df27c5cac741364e5ce8dfb07787ca3805853ee6b033b5",
	"0090_app_login.sql":                     "9ba3b6faa161530ab084df26803fb137b412b187364e1f811f0b2f8ee49e9b7d",
	"0091_songs.sql":                         "3a151f578b3bf0d5ee1475c50372363d6ad9d5c1ab0a788ac3e296217ba56367",
	"0092_song_link_queue.sql":               "e6e517af4af1bd7cd2e6956ebd0df1a51d0e2cfc792facef0ce4af1fa9da0bd6",
	"0093_app_settings.sql":                  "58f850ccf52c843fb5d0f24034bcee9629586d32114add818a834f35c2516d04",
	"0094_invite_revocation.sql":             "da071bb18c7bf4593be51dc0dbd78335d2a6051ae0a31af8d05a729469b58f5e",
	"0100_events.sql":                        "80960ae6c02018cef1a8004313bde8da67052be2fb803ebe196d7bfeca7a70e2",
	"0101_voice_chats.sql":                   "9e3bbbe6845f692d8831b60fec1c4e20d8412bfaaeff3751a4c0e315cd459dc4",
	"0102_voice_chat_moderation.sql":         "6d7d675408b1d2f93f7774df15e47b831d75d7552fd67afbc6eabf00f791b2c6",
	"0103_audio_uploads.sql":                 "efa8d4c2b7473e41dd191b46ebbe530207b2af1aa066948a53b1a121360a8b3c",
	"0104_rate_limits.sql":                   "4cdd7d05ce2a53b8281d765251f88a19a55645ae690e49f5965609bb3a271848",
	"0105_app_login.sql":                     "3ab82cd61c4d2976e91a00621a3757b483ad0d24232b3d3bd956c646c3938dee",
	"0106_payment_schedules.sql":             "65fcb3f865c9c0d5a72be0c380ada7da94f1871e21ee9a3b3e7ae56c8a25f118",
	"0107_presence_status.sql":               "f6e340d39909498cfe5b88d884489deb05e9a766253ccf11e6d1fa2eca36e7c9",
	"0108_dm_calls.sql":                      "e2184d3b821a047c8dbe8ecb2a97577accd84b30b909a9011794568b3c5f6877",
	"0109_presence_seen.sql":                 "df0c7796a897c5817c87122b3cafbe63674b2e2e9160b848397ea924af5a9d6c",
	"0110_dm_member_mute.sql":                "f4b23fc71c3a8871f6c7e9c754a89877fc9ab5204f1ad79957d06e35cfa394e6",
	"0111_clear_unreachable_dm_unread.sql":   "65407227558b3a349f02612ebca14e080fcac9ee10daab0655d88d4a0ad3e07a",
	"0112_dm_call_participants.sql":          "ddd64d9286b313c6e60b16e9b5f0474af76d8a36fcfb601cac55c79e27794018",
	"0113_call_join_grace.sql":               "5ee21953a3b6e56712b9eb1c356143959461f99adf0833514c7655343b7be003",
	"0114_seed_kitty_paint.sql":              "5fe13d4d803e53498d89043de96f908927c56ed3f38e442167fb28139157f7a1",
	"0115_release_builds.sql":                "81209592d0da7cff610bdaff92b7aa51d3e87551788a970660e00ec30f2886df",
	"0116_mobile_presence.sql":               "9c0fcd1bd9430300a502e0179845f3a669847051a9ef6890ad97ed8116894582",
	"0117_new_year_rockets.sql":              "6f40c142940c1f843f277ea22fbeb86f3cff91d906301444a5ef93f98f9618e2",
}

func TestMigrationsUnchanged() {
	log.Printf("Validating migration checksums")
	names, err := fs.Glob(Files, "migrations/*.sql")
	if err != nil {
		log.Fatal(err)
	}
	for _, path := range names {
		name := path[len("migrations/"):]
		content, err := fs.ReadFile(Files, path)
		if err != nil {
			log.Fatal(err)
		}
		sum := sha256.Sum256(content)
		want, ok := appliedChecksums[name]
		switch {
		case !ok:
			log.Fatalf("%s has no pinned checksum: append %q to appliedChecksums", name, hex.EncodeToString(sum[:]))
		case want != hex.EncodeToString(sum[:]):
			log.Fatalf("%s was edited after it was applied; restore it and put the change in a new migration", name)
		}
	}
}
