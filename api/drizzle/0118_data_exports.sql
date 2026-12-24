CREATE TABLE "data_exports" (
	"id" uuid PRIMARY KEY DEFAULT gen_random_uuid() NOT NULL,
	"user_id" uuid NOT NULL,
	"status" text DEFAULT 'queued' NOT NULL,
	"requested_at" timestamp (3) with time zone DEFAULT now() NOT NULL,
	"run_at" timestamp (3) with time zone DEFAULT now() NOT NULL,
	"lease" uuid,
	"lease_until" timestamp (3) with time zone,
	"attempts" integer DEFAULT 0 NOT NULL,
	"started_at" timestamp (3) with time zone,
	"ready_at" timestamp (3) with time zone,
	"expires_at" timestamp (3) with time zone,
	"encrypted_key" text,
	CONSTRAINT "data_exports_status_check" CHECK ("data_exports"."status" in ('queued', 'running', 'ready', 'failed', 'expired')),
	CONSTRAINT "data_exports_lease_check" CHECK (("data_exports"."status" = 'running') = ("data_exports"."lease" is not null) and ("data_exports"."lease" is null) = ("data_exports"."lease_until" is null)),
	CONSTRAINT "data_exports_ready_check" CHECK (("data_exports"."status" = 'ready') = ("data_exports"."encrypted_key" is not null) and ("data_exports"."status" <> 'ready' or ("data_exports"."ready_at" is not null and "data_exports"."expires_at" is not null)))
);
--> statement-breakpoint
CREATE TABLE "data_export_files" (
	"export_id" uuid NOT NULL,
	"part" integer NOT NULL,
	"object_key" text NOT NULL,
	"upload_id" text,
	"bytes" bigint,
	CONSTRAINT "data_export_files_export_id_part_pk" PRIMARY KEY("export_id","part"),
	CONSTRAINT "data_export_files_object_key_unique" UNIQUE("object_key"),
	CONSTRAINT "data_export_files_part_check" CHECK ("data_export_files"."part" >= 1),
	CONSTRAINT "data_export_files_bytes_check" CHECK ("data_export_files"."bytes" > 0)
);
--> statement-breakpoint
ALTER TABLE "data_exports" ADD CONSTRAINT "data_exports_user_id_users_id_fk" FOREIGN KEY ("user_id") REFERENCES "public"."users"("id") ON DELETE cascade ON UPDATE no action;--> statement-breakpoint
ALTER TABLE "data_export_files" ADD CONSTRAINT "data_export_files_export_id_data_exports_id_fk" FOREIGN KEY ("export_id") REFERENCES "public"."data_exports"("id") ON DELETE cascade ON UPDATE no action;--> statement-breakpoint
CREATE UNIQUE INDEX "data_exports_user_active_idx" ON "data_exports" USING btree ("user_id") WHERE "data_exports"."status" in ('queued', 'running');--> statement-breakpoint
CREATE INDEX "data_exports_user_idx" ON "data_exports" USING btree ("user_id","requested_at" DESC NULLS LAST);--> statement-breakpoint
CREATE INDEX "data_exports_due_idx" ON "data_exports" USING btree ("requested_at") WHERE "data_exports"."status" in ('queued', 'running');--> statement-breakpoint
CREATE INDEX "data_exports_expiry_idx" ON "data_exports" USING btree ("expires_at") WHERE "data_exports"."status" = 'ready';--> statement-breakpoint
CREATE FUNCTION queue_deleted_data_export_file() RETURNS trigger LANGUAGE plpgsql AS $$
BEGIN
  INSERT INTO media_deletions (key) VALUES (OLD.object_key)
  ON CONFLICT (key) DO UPDATE SET available_at = now();
  RETURN OLD;
END;
$$;
--> statement-breakpoint
CREATE TRIGGER data_export_files_object_cleanup AFTER DELETE ON data_export_files
FOR EACH ROW EXECUTE FUNCTION queue_deleted_data_export_file();
