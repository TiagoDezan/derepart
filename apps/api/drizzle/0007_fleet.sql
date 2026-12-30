CREATE TABLE "company_invites" (
	"id" uuid PRIMARY KEY DEFAULT gen_random_uuid() NOT NULL,
	"org_id" uuid NOT NULL,
	"code" text NOT NULL,
	"role" text NOT NULL,
	"created_at" timestamp with time zone DEFAULT now() NOT NULL,
	"expires_at" timestamp with time zone NOT NULL,
	"used_at" timestamp with time zone
);
--> statement-breakpoint
CREATE TABLE "driver_positions" (
	"user_id" uuid PRIMARY KEY NOT NULL,
	"route_id" uuid NOT NULL,
	"lat" double precision NOT NULL,
	"lng" double precision NOT NULL,
	"at" timestamp with time zone NOT NULL
);
--> statement-breakpoint
ALTER TABLE "routes" DROP CONSTRAINT "routes_user_id_users_id_fk";
--> statement-breakpoint
ALTER TABLE "routes" ALTER COLUMN "user_id" DROP NOT NULL;--> statement-breakpoint
ALTER TABLE "memberships" ADD COLUMN "share_location" boolean DEFAULT false NOT NULL;--> statement-breakpoint
ALTER TABLE "organizations" ADD COLUMN "kind" text DEFAULT 'personal' NOT NULL;--> statement-breakpoint
ALTER TABLE "routes" ADD COLUMN "scheduled_on" date;--> statement-breakpoint
ALTER TABLE "routes" ADD COLUMN "depart_time" text;--> statement-breakpoint
ALTER TABLE "company_invites" ADD CONSTRAINT "company_invites_org_id_organizations_id_fk" FOREIGN KEY ("org_id") REFERENCES "public"."organizations"("id") ON DELETE cascade ON UPDATE no action;--> statement-breakpoint
ALTER TABLE "driver_positions" ADD CONSTRAINT "driver_positions_user_id_users_id_fk" FOREIGN KEY ("user_id") REFERENCES "public"."users"("id") ON DELETE cascade ON UPDATE no action;--> statement-breakpoint
ALTER TABLE "driver_positions" ADD CONSTRAINT "driver_positions_route_id_routes_id_fk" FOREIGN KEY ("route_id") REFERENCES "public"."routes"("id") ON DELETE cascade ON UPDATE no action;--> statement-breakpoint
CREATE UNIQUE INDEX "company_invites_code_uq" ON "company_invites" USING btree ("code");--> statement-breakpoint
CREATE INDEX "company_invites_org_idx" ON "company_invites" USING btree ("org_id");--> statement-breakpoint
ALTER TABLE "routes" ADD CONSTRAINT "routes_user_id_users_id_fk" FOREIGN KEY ("user_id") REFERENCES "public"."users"("id") ON DELETE set null ON UPDATE no action;--> statement-breakpoint
CREATE INDEX "routes_org_day_idx" ON "routes" USING btree ("org_id","scheduled_on");--> statement-breakpoint
ALTER TABLE "company_invites" ENABLE ROW LEVEL SECURITY;--> statement-breakpoint
ALTER TABLE "driver_positions" ENABLE ROW LEVEL SECURITY;