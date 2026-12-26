CREATE TABLE "new_year_rockets" (
	"year" integer NOT NULL,
	"user_id" uuid NOT NULL,
	"length" text NOT NULL,
	"shape" text NOT NULL,
	"color" text NOT NULL,
	"trail" text NOT NULL,
	"explosion" text NOT NULL,
	"created_at" timestamp (3) with time zone DEFAULT now() NOT NULL,
	"updated_at" timestamp (3) with time zone DEFAULT now() NOT NULL,
	CONSTRAINT "new_year_rockets_year_user_id_pk" PRIMARY KEY("year","user_id"),
	CONSTRAINT "new_year_rockets_explosion_check" CHECK ("new_year_rockets"."explosion" in ('burst', 'willow', 'heart', 'cat'))
);
--> statement-breakpoint
CREATE TABLE "new_year_invites" (
	"year" integer NOT NULL,
	"user_id" uuid NOT NULL,
	CONSTRAINT "new_year_invites_year_user_id_pk" PRIMARY KEY("year","user_id")
);
--> statement-breakpoint
ALTER TABLE "new_year_rockets" ADD CONSTRAINT "new_year_rockets_user_id_users_id_fk" FOREIGN KEY ("user_id") REFERENCES "public"."users"("id") ON DELETE cascade ON UPDATE no action;--> statement-breakpoint
ALTER TABLE "new_year_invites" ADD CONSTRAINT "new_year_invites_user_id_users_id_fk" FOREIGN KEY ("user_id") REFERENCES "public"."users"("id") ON DELETE cascade ON UPDATE no action;--> statement-breakpoint
CREATE INDEX "new_year_rockets_user_idx" ON "new_year_rockets" USING btree ("user_id");--> statement-breakpoint
CREATE INDEX "new_year_invites_user_idx" ON "new_year_invites" USING btree ("user_id");
