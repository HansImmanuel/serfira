package com.serfira.contract.infrastructure;

import com.serfira.contract.domain.Contract;
import com.serfira.contract.domain.ContractStatus;
import org.springframework.data.domain.Limit;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.repository.EntityGraph;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.JpaSpecificationExecutor;
import org.springframework.data.jpa.repository.Lock;
import jakarta.persistence.LockModeType;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;
import org.springframework.data.jpa.domain.Specification;

import java.util.Collection;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

/**
 * Persistence for {@link Contract}. Uniqueness of {@code contract_no} is enforced by the database,
 * as is "one live contract per (customer, asset)" (V7 {@code uq_contract_live_asset}).
 *
 * <p>The list/detail reads fetch {@code customer} and {@code asset} together with the contract so a
 * response can be assembled without per-row lazy loads.
 */
public interface ContractRepository extends JpaRepository<Contract, UUID>, JpaSpecificationExecutor<Contract> {

	Optional<Contract> findByContractNo(String contractNo);

	/** Used by the invariant-18 guard: is there already a live contract for this customer + asset? */
	boolean existsByCustomerIdAndAssetIdAndStatusIn(UUID customerId, UUID assetId, Collection<ContractStatus> statuses);

	/** The same live-pair check, ignoring one contract: a draft being updated does not conflict with itself. */
	boolean existsByCustomerIdAndAssetIdAndStatusInAndIdNot(UUID customerId, UUID assetId,
			Collection<ContractStatus> statuses, UUID excludedId);

	@EntityGraph(attributePaths = {"customer", "asset"})
	@Override
	Page<Contract> findAll(Specification<Contract> spec, Pageable pageable);

	@EntityGraph(attributePaths = {"customer", "asset"})
	@Query("select c from Contract c where c.id = :id")
	Optional<Contract> findDetailById(@Param("id") UUID id);

	/**
	 * Loads the contract {@code FOR UPDATE} and bumps its {@code @Version} (ADR-020 D5). A payment void reads its
	 * eligibility through this, so it serializes with every transaction that closes the contract: a closer that
	 * committed first is seen as committed (CLOSED), and a closer that runs second blocks on the row lock and then
	 * fails its versioned update, so its retry re-reads the voided state.
	 */
	@Lock(LockModeType.PESSIMISTIC_FORCE_INCREMENT)
	@Query("select c from Contract c where c.id = :id")
	Optional<Contract> findByIdForVoid(@Param("id") UUID id);

	/**
	 * Loads the contract {@code FOR SHARE}. A payment takes this before its first contract read: shared locks do not
	 * conflict with each other, so payments on one contract never wait for one another, but a settlement holding
	 * {@link #findByIdForSettlement} makes the payment wait and then read the committed (closed) row.
	 */
	@Lock(LockModeType.PESSIMISTIC_READ)
	@Query("select c from Contract c where c.id = :id")
	Optional<Contract> findByIdForPayment(@Param("id") UUID id);

	/**
	 * Loads the contract {@code FOR UPDATE}. A settlement execution takes this before its first contract read, so it
	 * waits for every uncommitted payment on the contract and then sees the credit those payments booked.
	 */
	@Lock(LockModeType.PESSIMISTIC_WRITE)
	@Query("select c from Contract c where c.id = :id")
	Optional<Contract> findByIdForSettlement(@Param("id") UUID id);

	/**
	 * Keyset page for background servicing (CR-08): ACTIVE ids after a cursor, ascending, capped by
	 * {@code limit}. Never exposes entities across modules. The first page passes the all-zero UUID sentinel
	 * ({@code 00000000-0000-0000-0000-000000000000}) so the {@code afterId} bind is always a typed non-null
	 * UUID (avoids the X-13 {@code 42P18} untyped-null failure); that sentinel is strictly less than every
	 * {@code GenerationType.UUID}/{@code gen_random_uuid()} id, so it selects the true first page.
	 */
	@Query("select c.id from Contract c where c.status = :status and c.id > :afterId order by c.id")
	List<UUID> findActiveContractIdsAfter(@Param("status") ContractStatus status,
			@Param("afterId") UUID afterId, Limit limit);

	boolean existsByIdAndStatus(UUID id, ContractStatus status);

	/**
	 * The customer name of every contract that has been activated, whatever its status now, for the aging
	 * report's rows (T37): a report for a past date also shows contracts closed since. Scalars only, so no
	 * {@code Customer} is hydrated and no PII column is decrypted (see {@link ContractCustomerName}).
	 */
	@Query("""
			select c.id as contractId, cu.fullName as fullName
			from Contract c join c.customer cu
			where c.status <> com.serfira.contract.domain.ContractStatus.DRAFT
			""")
	List<ContractCustomerName> findActivatedContractCustomerNames();
}