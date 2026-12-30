CREATE TABLE "company_plans" (
	"user_id" uuid PRIMARY KEY NOT NULL,
	"store" text NOT NULL,
	"reference" text NOT NULL,
	"max_drivers" integer NOT NULL,
	"until" timestamp with time zone NOT NULL,
	"purchased_at" timestamp with time zone NOT NULL,
	"checked_at" timestamp with time zone NOT NULL
);
--> statement-breakpoint
ALTER TABLE "company_plans" ADD CONSTRAINT "company_plans_user_id_users_id_fk" FOREIGN KEY ("user_id") REFERENCES "public"."users"("id") ON DELETE cascade ON UPDATE no action;--> statement-breakpoint
ALTER TABLE "company_plans" ENABLE ROW LEVEL SECURITY;