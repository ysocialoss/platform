import { eq } from "drizzle-orm";
import { z } from "zod";
import { db } from "./db/index.ts";
import { appSettings } from "./db/schema.ts";

type Reader = Pick<typeof db, "select">;
type Writer = Pick<typeof db, "insert" | "delete">;

export type Setting<T> = { key: string; schema: z.ZodType<T>; standard: () => T };

export const signupsOpenSetting: Setting<boolean> = {
  key: "signups.open",
  schema: z.boolean(),
  standard: () => true,
};

export async function storedSetting<T>(database: Reader, setting: Setting<T>): Promise<T | null> {
  const [row] = await database.select({ value: appSettings.value }).from(appSettings)
    .where(eq(appSettings.key, setting.key));
  const parsed = setting.schema.safeParse(row?.value);
  return parsed.success ? parsed.data : null;
}

export async function readSetting<T>(database: Reader, setting: Setting<T>): Promise<T> {
  return (await storedSetting(database, setting)) ?? setting.standard();
}

export async function writeSetting<T>(database: Writer, setting: Setting<T>, value: T | null, userId: string) {
  if (value === null) {
    await database.delete(appSettings).where(eq(appSettings.key, setting.key));
    return;
  }
  await database.insert(appSettings).values({ key: setting.key, value, updatedBy: userId })
    .onConflictDoUpdate({ target: appSettings.key, set: { value, updatedBy: userId, updatedAt: new Date() } });
}
