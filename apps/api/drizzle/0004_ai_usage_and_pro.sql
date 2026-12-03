CREATE TABLE "ai_usage" (
	"user_id" uuid NOT NULL,
	"period" text NOT NULL,
	"reads" integer DEFAULT 0 NOT NULL,
	"cost_micro_usd" integer DEFAULT 0 NOT NULL,
	"updated_at" timestamp with time zone DEFAULT now() NOT NULL,
	CONSTRAINT "ai_usage_user_id_period_pk" PRIMARY KEY("user_id","period")
);
--> statement-breakpoint
ALTER TABLE "user_settings" ADD COLUMN "pro_until" timestamp with time zone;--> statement-breakpoint
ALTER TABLE "user_settings" ADD COLUMN "pro_product_id" text;--> statement-breakpoint
ALTER TABLE "user_settings" ADD COLUMN "pro_original_transaction_id" text;--> statement-breakpoint
ALTER TABLE "ai_usage" ADD CONSTRAINT "ai_usage_user_id_users_id_fk" FOREIGN KEY ("user_id") REFERENCES "public"."users"("id") ON DELETE cascade ON UPDATE no action;--> statement-breakpoint
CREATE INDEX "ai_usage_period_idx" ON "ai_usage" USING btree ("period");--> statement-breakpoint
-- Same as 0002: RLS without policies, only the API (table owner) reads it.
ALTER TABLE "ai_usage" ENABLE ROW LEVEL SECURITY;
