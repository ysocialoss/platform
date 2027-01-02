ALTER TABLE "releases" ADD COLUMN "build" bigint;--> statement-breakpoint
CREATE INDEX "releases_app_build_idx" ON "releases" USING btree ("app","build");
