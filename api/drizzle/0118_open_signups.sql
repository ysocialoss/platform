ALTER TABLE "users" ADD COLUMN "new_until" timestamp (3) with time zone;--> statement-breakpoint
ALTER TABLE "users" ADD COLUMN "held_at" timestamp (3) with time zone;--> statement-breakpoint
ALTER TABLE "users" ADD COLUMN "hold_reason" text;--> statement-breakpoint
ALTER TABLE "users" ALTER COLUMN "approved_at" SET DEFAULT now();--> statement-breakpoint
ALTER TABLE "users" ALTER COLUMN "new_until" SET DEFAULT now() + interval '72 hours';--> statement-breakpoint
UPDATE "users" SET "approved_at" = now(), "new_until" = now() + interval '72 hours' WHERE "approved_at" IS NULL;--> statement-breakpoint
DROP INDEX IF EXISTS "users_waitlist_idx";--> statement-breakpoint
CREATE INDEX "users_held_idx" ON "users" USING btree ("held_at","id") WHERE "users"."held_at" is not null;--> statement-breakpoint
CREATE INDEX "users_new_idx" ON "users" USING btree ("new_until") WHERE "users"."new_until" is not null;--> statement-breakpoint
ALTER TABLE "auth_identities" ADD COLUMN "standing" text;--> statement-breakpoint
ALTER TABLE "auth_identities" ADD COLUMN "standing_at" timestamp with time zone;--> statement-breakpoint
ALTER TABLE "auth_identities" ADD CONSTRAINT "auth_identities_standing_check" CHECK ("auth_identities"."standing" is null or "auth_identities"."standing" in ('banned', 'held'));--> statement-breakpoint
CREATE TABLE "account_alerts" (
	"id" uuid PRIMARY KEY DEFAULT gen_random_uuid() NOT NULL,
	"user_id" uuid NOT NULL,
	"kind" text NOT NULL,
	"detail" text DEFAULT '' NOT NULL,
	"created_at" timestamp (3) with time zone DEFAULT now() NOT NULL,
	"resolved_at" timestamp (3) with time zone,
	CONSTRAINT "account_alerts_kind_check" CHECK ("account_alerts"."kind" in ('rate_limit', 'daily_block', 'repeated_text', 'referral_burst'))
);--> statement-breakpoint
ALTER TABLE "account_alerts" ADD CONSTRAINT "account_alerts_user_id_users_id_fk" FOREIGN KEY ("user_id") REFERENCES "public"."users"("id") ON DELETE cascade ON UPDATE no action;--> statement-breakpoint
CREATE INDEX "account_alerts_user_idx" ON "account_alerts" USING btree ("user_id","created_at" DESC);--> statement-breakpoint
CREATE INDEX "account_alerts_open_idx" ON "account_alerts" USING btree ("created_at" DESC) WHERE "account_alerts"."resolved_at" is null;--> statement-breakpoint
CREATE TABLE "referral_links" (
	"user_id" uuid PRIMARY KEY NOT NULL,
	"code" text NOT NULL,
	"created_at" timestamp with time zone DEFAULT now() NOT NULL,
	CONSTRAINT "referral_links_code_unique" UNIQUE("code")
);--> statement-breakpoint
ALTER TABLE "referral_links" ADD CONSTRAINT "referral_links_user_id_users_id_fk" FOREIGN KEY ("user_id") REFERENCES "public"."users"("id") ON DELETE cascade ON UPDATE no action;--> statement-breakpoint
CREATE TABLE "referrals" (
	"user_id" uuid PRIMARY KEY NOT NULL,
	"inviter_id" uuid NOT NULL,
	"joined_at" timestamp with time zone DEFAULT now() NOT NULL
);--> statement-breakpoint
ALTER TABLE "referrals" ADD CONSTRAINT "referrals_user_id_users_id_fk" FOREIGN KEY ("user_id") REFERENCES "public"."users"("id") ON DELETE cascade ON UPDATE no action;--> statement-breakpoint
ALTER TABLE "referrals" ADD CONSTRAINT "referrals_inviter_id_users_id_fk" FOREIGN KEY ("inviter_id") REFERENCES "public"."users"("id") ON DELETE cascade ON UPDATE no action;--> statement-breakpoint
CREATE INDEX "referrals_inviter_idx" ON "referrals" USING btree ("inviter_id","joined_at" DESC);--> statement-breakpoint
INSERT INTO "referrals" ("user_id", "inviter_id", "joined_at")
SELECT "redeemed_by", "inviter_id", "redeemed_at" FROM "invites" WHERE "redeemed_by" IS NOT NULL AND "redeemed_at" IS NOT NULL
ON CONFLICT DO NOTHING;--> statement-breakpoint
ALTER TABLE "moderation_decisions" DROP CONSTRAINT "moderation_decisions_action_check";--> statement-breakpoint
ALTER TABLE "moderation_decisions" ADD CONSTRAINT "moderation_decisions_action_check" CHECK ("moderation_decisions"."action" in ('remove_post', 'hide_post', 'remove_media', 'edit_post', 'clear_profile', 'edit_profile', 'ban', 'remove_account', 'remove_message', 'hold_account'));
