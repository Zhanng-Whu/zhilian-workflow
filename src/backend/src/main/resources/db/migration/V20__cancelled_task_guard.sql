-- Late background results must never reopen an explicitly cancelled task.
CREATE FUNCTION prevent_cancelled_task_reopen() RETURNS trigger LANGUAGE plpgsql AS $$
BEGIN
 IF OLD.status='CANCELLED' AND NEW.status IS DISTINCT FROM 'CANCELLED' THEN
   RAISE EXCEPTION 'Cancelled task cannot resume' USING ERRCODE='23514';
 END IF;
 RETURN NEW;
END $$;
CREATE TRIGGER guard_cancelled_task BEFORE UPDATE ON work_tasks
 FOR EACH ROW EXECUTE FUNCTION prevent_cancelled_task_reopen();
