import type { BannerCrop, Paint, userSchema } from "./api";
import type { z } from "zod/mini";
import type { NavigationItem } from "./navigation-items";

/*
 * Shapes of the plain objects `@ysocialoss/shared` resolves to. Its TypeScript definitions type
 * them as `any`, so call sites annotate results with these, e.g.
 * `const session: Session = await AuthApi.session(signal)`.
 */

/** A user as embedded in posts, activity and profiles (`AuthApi.onboard`). */
export type User = z.infer<typeof userSchema>;

/** A paint in the catalog with the current user's ownership (`PaintsApi.paints`). */
export type CatalogPaint = Paint & {
  isFree: boolean;
  owned: boolean;
};

/** The signed-in user, with the settings only they can see. */
export type SessionUser = User & {
  pronouns: string;
  bannerUrl: string | null;
  bannerCrop: BannerCrop | null;
  /** `null` means the default navigation. */
  navigation: NavigationItem[] | null;
  feedPersonalize: boolean;
  namePaintsDisabled: boolean;
  namePaintAnimationsDisabled: boolean;
};

/** The name paint settings of a [SessionUser]. */
export type NamePaintPreference = "namePaintsDisabled" | "namePaintAnimationsDisabled";

/** `GET /auth/me` (`AuthApi.session`), with defaults filled in. */
export type Session =
  | { authenticated: false }
  | {
      authenticated: true;
      needsOnboarding: true;
      user: null;
      avatarUrl: string | null;
      suggestedHandle: string;
      suggestedDisplayName: string;
      termsVersion: string;
    }
  | {
      authenticated: true;
      needsOnboarding: false;
      pendingApproval: boolean;
      translation: boolean;
      ban: {
        /** ISO 8601. */
        at: string;
        reason: string | null;
        by: string | null;
        byProfileHandle: string | null;
      } | null;
      user: SessionUser;
      avatarUrl: string | null;
      suggestedHandle: string;
      termsCurrent: boolean | null;
      termsVersion: string;
      feedChoiceNeeded: boolean;
    };

/** A topic and how many posts use it; `name` is lowercase, without `#` (`SuggestionsApi.topics`). */
export type Topic = { name: string; count: number };

/** `GET /api/topics` (`TopicsApi.trendingTopics`): the most used topics of the last `windowHours` hours. */
export type TrendingTopics = { topics: Topic[]; windowHours: number };

/** `GET /api/topics/:name` (`TopicsApi.topicSummary`): the topic as the server normalizes it, and how many posts use it. */
export type TopicSummary = { name: string; posts: number };

/** Someone found by a search (`SearchApi`). */
export type SearchUser = User & { bio: string; followerCount: number };

/** `GET /api/search` (`SearchApi.overview`): the best few people and topics, and whether there are more of each. */
export type SearchOverview = {
  users: SearchUser[];
  topics: Topic[];
  moreUsers: boolean;
  moreTopics: boolean;
};

/** `GET /api/search?type=users` (`SearchApi.users`). */
export type SearchUsersPage = { users: SearchUser[]; nextCursor: string | null };

/** `GET /api/search?type=topics` (`SearchApi.topics`). */
export type SearchTopicsPage = { topics: Topic[]; nextCursor: string | null };
