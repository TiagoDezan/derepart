ALTER TABLE "saved_places" ADD COLUMN "kind" text DEFAULT 'other' NOT NULL;--> statement-breakpoint
ALTER TABLE "saved_places" ADD COLUMN "street" text;--> statement-breakpoint
ALTER TABLE "saved_places" ADD COLUMN "number" text;--> statement-breakpoint
ALTER TABLE "saved_places" ADD COLUMN "postal_code" text;--> statement-breakpoint
ALTER TABLE "saved_places" ADD COLUMN "city" text;--> statement-breakpoint
ALTER TABLE "saved_places" ADD COLUMN "province" text;