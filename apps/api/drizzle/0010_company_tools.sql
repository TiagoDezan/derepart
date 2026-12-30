CREATE TABLE "company_doors" (
	"org_id" uuid NOT NULL,
	"place_hash" text NOT NULL,
	"note_enc" text,
	"lat" double precision,
	"lng" double precision,
	"updated_by" uuid,
	"updated_at" timestamp with time zone NOT NULL,
	"used_at" timestamp with time zone NOT NULL,
	CONSTRAINT "company_doors_org_id_place_hash_pk" PRIMARY KEY("org_id","place_hash")
);
--> statement-breakpoint
CREATE TABLE "delivery_proofs" (
	"delivery_id" uuid PRIMARY KEY NOT NULL,
	"at" timestamp with time zone NOT NULL,
	"added_at" timestamp with time zone,
	"received_by_enc" text,
	"has_photo" boolean NOT NULL,
	"has_signature" boolean NOT NULL
);
--> statement-breakpoint
ALTER TABLE "deliveries" ADD COLUMN "parcels" integer DEFAULT 1 NOT NULL;--> statement-breakpoint
ALTER TABLE "deliveries" ADD COLUMN "skills" text[] DEFAULT '{}' NOT NULL;--> statement-breakpoint
ALTER TABLE "deliveries" ADD COLUMN "track_token" text;--> statement-breakpoint
ALTER TABLE "memberships" ADD COLUMN "skills" text[] DEFAULT '{}' NOT NULL;--> statement-breakpoint
ALTER TABLE "vehicles" ADD COLUMN "capacity" integer;--> statement-breakpoint
ALTER TABLE "company_doors" ADD CONSTRAINT "company_doors_org_id_organizations_id_fk" FOREIGN KEY ("org_id") REFERENCES "public"."organizations"("id") ON DELETE cascade ON UPDATE no action;--> statement-breakpoint
ALTER TABLE "company_doors" ADD CONSTRAINT "company_doors_updated_by_users_id_fk" FOREIGN KEY ("updated_by") REFERENCES "public"."users"("id") ON DELETE set null ON UPDATE no action;--> statement-breakpoint
ALTER TABLE "delivery_proofs" ADD CONSTRAINT "delivery_proofs_delivery_id_deliveries_id_fk" FOREIGN KEY ("delivery_id") REFERENCES "public"."deliveries"("id") ON DELETE cascade ON UPDATE no action;--> statement-breakpoint
CREATE UNIQUE INDEX "deliveries_track_uq" ON "deliveries" USING btree ("track_token");--> statement-breakpoint
ALTER TABLE "company_doors" ENABLE ROW LEVEL SECURITY;--> statement-breakpoint
ALTER TABLE "delivery_proofs" ENABLE ROW LEVEL SECURITY;