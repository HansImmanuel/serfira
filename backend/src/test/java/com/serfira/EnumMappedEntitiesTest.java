package com.serfira;

import static org.assertj.core.api.Assertions.assertThat;

import jakarta.persistence.Embeddable;
import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.MappedSuperclass;
import java.lang.reflect.Field;
import java.util.ArrayList;
import java.util.List;
import java.util.Set;
import java.util.TreeSet;
import org.junit.jupiter.api.Test;
import org.springframework.context.annotation.ClassPathScanningCandidateComponentProvider;
import org.springframework.core.type.filter.AnnotationTypeFilter;
import org.springframework.util.ClassUtils;

/**
 * Keeps the README's list of enum-mapped entities current. A column mapped to a Java enum cannot be read by an
 * instance whose enum lacks the stored value, so a new value has to follow the two-release rule in the README
 * section "Schema changes and rolling deploys". That section lists the entities the rule covers. When this test
 * fails, update that list and this one together.
 */
class EnumMappedEntitiesTest {

	private static final Set<String> DOCUMENTED = Set.of("AppUser", "Asset", "Contract", "ContractCredit",
			"ContractCreditApplication", "ContractLifecycleEvent", "Installment", "JobRun", "JournalEntry",
			"JournalLine", "OutboxEvent", "Payment", "PaymentAllocation", "PenaltyAdjustment", "SettlementAllocation",
			"SettlementQuote");

	@Test
	void theEnumMappedEntitiesAreTheOnesTheReadmeLists() {
		assertThat(enumMappedTypes()).containsExactlyInAnyOrderElementsOf(DOCUMENTED);
	}

	@Test
	void everyEnumColumnIsStoredByName() {
		// The rule assumes the column holds the constant's name: an ORDINAL mapping would also break when
		// constants are reordered, which the rule does not cover.
		assertThat(enumFields()).isNotEmpty()
				.allSatisfy(field -> assertThat(field.getAnnotation(Enumerated.class).value())
						.as(field.getDeclaringClass().getSimpleName() + "." + field.getName())
						.isEqualTo(EnumType.STRING));
	}

	private static Set<String> enumMappedTypes() {
		Set<String> names = new TreeSet<>();
		enumFields().forEach(field -> names.add(field.getDeclaringClass().getSimpleName()));
		return names;
	}

	private static List<Field> enumFields() {
		ClassPathScanningCandidateComponentProvider scanner = new ClassPathScanningCandidateComponentProvider(false);
		scanner.addIncludeFilter(new AnnotationTypeFilter(Entity.class));
		scanner.addIncludeFilter(new AnnotationTypeFilter(Embeddable.class));
		scanner.addIncludeFilter(new AnnotationTypeFilter(MappedSuperclass.class));

		List<Field> fields = new ArrayList<>();
		scanner.findCandidateComponents("com.serfira").forEach(definition -> {
			Class<?> type = ClassUtils.resolveClassName(definition.getBeanClassName(),
					EnumMappedEntitiesTest.class.getClassLoader());
			for (Field field : type.getDeclaredFields()) {
				if (field.isAnnotationPresent(Enumerated.class)) {
					fields.add(field);
				}
			}
		});
		return fields;
	}
}
