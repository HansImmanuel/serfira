-- T46 review: run the per-installment component caps on credit-application writes too.
--
-- V26 made assert_payment_allocation_component_caps() count credit-funded amounts per component, but the
-- trigger only fires on payment_allocation. A credit-application write that bypasses the credit engine
-- could over-apply a component, and the next payment would then fail the cap at commit instead of the
-- write that caused it. The function reads NEW/OLD.installment_id, which contract_credit_application
-- carries, so it is reused unchanged. Its penalty check (payments + credit <= penalty - adjustments) is
-- the same inequality as assert_penalty_adjustment_cap(), so one trigger covers both caps.
--
-- Numbered V28, not V27: V27 is T47's login_failure migration, merged after T46.

CREATE CONSTRAINT TRIGGER trg_contract_credit_application_component_caps_deferred
    AFTER INSERT OR UPDATE OR DELETE ON contract_credit_application
    DEFERRABLE INITIALLY DEFERRED
    FOR EACH ROW EXECUTE FUNCTION assert_payment_allocation_component_caps();
