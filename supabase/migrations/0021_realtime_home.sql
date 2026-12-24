-- 3.1: budget, shopping, chores and calendar changes appear live on the family's open apps (RLS applies)
alter publication supabase_realtime add table public.budget_entries, public.budget_limits, public.recurring_payments, public.list_items, public.shopping_lists, public.chores, public.chore_completions, public.events;
