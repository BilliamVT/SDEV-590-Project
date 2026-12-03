package com.housework.api.household;

import java.util.List;
import java.util.Objects;
import java.util.LinkedHashSet;
import java.util.Collection;
import java.time.ZoneId;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import com.housework.api.household.HouseholdDtos.HouseholdResponse;
import com.housework.api.user.AppUser;
import com.housework.api.user.AppUserRepository;

/**
 * Households and membership. The household is always the logged-in user's own; nothing
 * here takes a household ID from the request (decision record 0005). Logs by ID only.
 */
@Service
public class HouseholdService {

	private static final Logger log = LoggerFactory.getLogger(HouseholdService.class);

	private static final int INVITE_CODE_ATTEMPTS = 5;

	private final HouseholdRepository households;

	private final AppUserRepository users;

	HouseholdService(HouseholdRepository households, AppUserRepository users) {
		this.households = households;
		this.users = users;
	}

	@Transactional(readOnly = true)
	public HouseholdResponse get(long userId) {
		return response(householdOf(user(userId)));
	}

	/** After sign-up, a user without a household creates one (or joins one with an invite code). */
	@Transactional
	public HouseholdResponse create(long userId, String name, String timeZone) {
		AppUser user = user(userId);
		if (user.getHouseholdId() != null) {
			throw new AlreadyInHouseholdException();
		}
		Household household = households.save(new Household(name.strip(), validTimeZone(timeZone), uniqueInviteCode()));
		user.moveToHousehold(household.getId());
		log.info("User {} created household {}", user.getId(), household.getId());
		return response(household);
	}

	/**
	 * Moves the user into the household with this invite code. If they were the last member of
	 * their old household, it's deleted along with its tasks (the front end warns first).
	 */
	@Transactional
	public HouseholdResponse join(long userId, String inviteCode) {
		AppUser user = user(userId);
		Household target = households.findByInviteCode(InviteCodes.normalize(inviteCode))
			.orElseThrow(InviteCodeNotFoundException::new);
		Long previousId = user.getHouseholdId();
		if (target.getId().equals(previousId)) {
			return response(target);
		}
		user.moveToHousehold(target.getId());
		users.saveAndFlush(user);
		log.info("User {} joined household {}", user.getId(), target.getId());
		if (previousId != null) {
			// What they were assigned in the old household goes back to Anyone (BILLIAMVT-64), and
			// what they'd started there isn't in progress any more (BILLIAMVT-78)
			households.unassignTasks(previousId, user.getId());
			households.unassignOccurrences(previousId, user.getId());
			households.unstartTasks(previousId, user.getId());
			households.unstartOccurrences(previousId, user.getId());
		}
		deleteIfEmpty(previousId);
		return response(target);
	}

	/**
	 * Deletes a household once its last member has left (joined another one, or deleted their
	 * account). The database removes its tasks and occurrences with it (V1 cascade).
	 */
	@Transactional
	public void deleteIfEmpty(Long householdId) {
		if (householdId != null && users.countByHouseholdId(householdId) == 0) {
			households.deleteById(householdId);
			// Run the delete (and the database's cascade to tasks) now, not at commit
			households.flush();
			log.info("Deleted household {}: no members left", householdId);
		}
	}

	/** Changes the household's settings; any member can. Names aren't logged. */
	@Transactional
	public HouseholdResponse update(long userId, String name) {
		AppUser user = user(userId);
		Household household = householdOf(user);
		household.rename(name.strip());
		log.info("User {} renamed household {}", user.getId(), household.getId());
		return response(household);
	}

	/** Replaces the invite code; the old one stops working. */
	@Transactional
	public HouseholdResponse regenerateInviteCode(long userId) {
		AppUser user = user(userId);
		Household household = householdOf(user);
		household.replaceInviteCode(uniqueInviteCode());
		log.info("User {} replaced the invite code of household {}", user.getId(), household.getId());
		return response(household);
	}

	/**
	 * Checks that an assignee is a member of the household (BILLIAMVT-64); null (Anyone) always
	 * passes. Unknown users and other households' members get the same error.
	 */
	@Transactional(readOnly = true)
	public void checkMember(long householdId, Long userId) {
		if (userId == null) {
			return;
		}
		boolean member = users.findById(userId).map(u -> Long.valueOf(householdId).equals(u.getHouseholdId())).orElse(false);
		if (!member) {
			throw new InvalidAssigneeException();
		}
	}

	/**
	 * Several assignees, or members who did something (BILLIAMVT-77): each must be in the household.
	 * Returns them without repeats, in the order given.
	 */
	@Transactional(readOnly = true)
	public List<Long> members(long householdId, Collection<Long> userIds) {
		if (userIds.stream().anyMatch(Objects::isNull)) {
			throw new InvalidAssigneeException();
		}
		List<Long> distinct = List.copyOf(new LinkedHashSet<>(userIds));
		distinct.forEach(userId -> checkMember(householdId, userId));
		return distinct;
	}

	/** The logged-in user's household, for code that stores data in it (decision record 0005). */
	@Transactional(readOnly = true)
	public Household householdOf(long userId) {
		return householdOf(user(userId));
	}

	private AppUser user(long userId) {
		// CurrentUserJwtConverter has already checked that this user exists
		return users.findById(userId).orElseThrow();
	}

	private Household householdOf(AppUser user) {
		if (user.getHouseholdId() == null) {
			throw new NoHouseholdException();
		}
		return households.findById(user.getHouseholdId()).orElseThrow(NoHouseholdException::new);
	}

	private HouseholdResponse response(Household household) {
		return HouseholdResponse.from(household, users.findAllByHouseholdIdOrderById(household.getId()));
	}

	private String uniqueInviteCode() {
		for (int attempt = 0; attempt < INVITE_CODE_ATTEMPTS; attempt++) {
			String code = InviteCodes.generate();
			if (!households.existsByInviteCode(code)) {
				return code;
			}
		}
		throw new IllegalStateException("Couldn't generate a unique invite code");
	}

	/** Region IDs only (America/New_York), not offsets like +05:00 that ignore daylight saving. */
	private static String validTimeZone(String timeZone) {
		String zone = timeZone == null ? "" : timeZone.strip();
		if (!ZoneId.getAvailableZoneIds().contains(zone)) {
			throw new InvalidTimeZoneException();
		}
		return zone;
	}

}
